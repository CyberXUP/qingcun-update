package com.douyin.pocket;

import android.app.Service;
import android.content.ContentValues;
import android.content.ContentProviderOperation;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.DocumentsContract;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

public final class DownloadService extends Service {
    static final int MAX_ACTIVE = 5;
    static final long MAX_BYTES = 2L * 1024 * 1024 * 1024;
    private final java.util.concurrent.ExecutorService workers = Executors.newCachedThreadPool();
    private final java.util.concurrent.Semaphore slots = new java.util.concurrent.Semaphore(MAX_ACTIVE, true);
    private final java.util.Map<String, Transfer> active = new java.util.LinkedHashMap<>();
    private PocketApp app;
    private static DownloadService running;
    private int latestStartId;
    private boolean batchResolving;
    private record Saved(File file, String mime, String ext, int albumIndex) {}

    @Override public void onCreate() { super.onCreate(); app = PocketApp.of(this); running = this; }
    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        latestStartId = startId;
        if (intent != null && "batch-start".equals(intent.getAction())) {
            // The batch may finish resolving before this service handles its start intent.
            // Keep the FGS only while resolution or a transfer is actually pending.
            batchResolving = app.batch.resolving() || !app.downloads.isEmpty();
            startForeground(Notices.TRANSFER, Notices.progress(this, "轻存",
                            batchResolving ? "正在解析批量链接" : "正在准备下载", -1),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            if (!batchResolving) stopWhenIdle();
            return START_NOT_STICKY;
        }
        if (intent != null && "cancel".equals(intent.getAction())) {
            var transfer = active.get(intent.getStringExtra("task"));
            if (transfer == null && !intent.hasExtra("task"))
                transfer = active.values().stream().filter(t -> t.job.single).findFirst().orElse(null);
            if (transfer != null) {
                transfer.cancel();
                app.markDownloadCancelled(transfer.job);
            }
            else if (!intent.hasExtra("task")) {
                for (var job : active.values()) {
                    job.cancel();
                    app.markDownloadCancelled(job.job);
                }
                app.batch.close();
                batchResolving = false;
                app.changed();
                stopWhenIdle();
            }
            return START_NOT_STICKY;
        }
        var job = intent == null ? null : app.downloads.get(intent.getStringExtra("task"));
        if (job == null || active.containsKey(job.id)) {
            if (active.isEmpty() && !batchResolving) {
                startForeground(Notices.TRANSFER, Notices.progress(this, "轻存", "没有等待中的下载", -1),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
                stopWhenIdle();
            }
            return START_NOT_STICKY;
        }
        accept(job);
        return START_NOT_STICKY;
    }

    static boolean addToRunningService(DownloadTask job) {
        if (running == null || !running.batchResolving) return false;
        running.accept(job);
        return true;
    }

    static void batchResolved() {
        if (running == null) return;
        running.batchResolving = false;
        running.stopWhenIdle();
    }

    private void accept(DownloadTask job) {
        var transfer = new Transfer(job);
        startForeground(Notices.TRANSFER, Notices.progress(this, "轻存", "下载任务 " + (active.size() + 1) + " 项", -1),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        active.put(job.id, transfer);
        workers.execute(transfer::run);
    }

    private void complete(Transfer transfer, Uri uri, String message) {
        if (active.remove(transfer.job.id) == null) return;
        app.downloadFinished(transfer.job, uri, message);
        stopWhenIdle();
    }

    private void stopWhenIdle() {
        if (active.isEmpty() && !batchResolving && app.downloads.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelfResult(latestStartId);
        }
    }

    @Override public void onTimeout(int startId, int type) {
        for (Transfer transfer : active.values()) transfer.cancel();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        if (running == this) running = null;
        for (Transfer transfer : active.values()) transfer.cancel();
        workers.shutdownNow();
        super.onDestroy();
    }

    static int[] albumIndexes(int[] requested,int count){
        if(count<=0)return null;
        if(requested==null)return java.util.stream.IntStream.range(0,count).toArray();
        for(int index:requested)if(index<0||index>=count)return null;
        return requested.length==0?null:java.util.Arrays.stream(requested).distinct().sorted().toArray();
    }
    private final class Transfer {
        private final DownloadTask job;
        private final List<File> temporary = new ArrayList<>();
        private final List<Uri> pending = new ArrayList<>();
        private boolean holdingSlot;
        private volatile boolean cancelled;
        private volatile HttpURLConnection connection;

        Transfer(DownloadTask job) { this.job = job; }

        void run() {
            try {
                acquire();
                awaitResume();
                var item = job.media;
                if (item.expired()) throw new IOException("作品地址已过期，请重新解析");
                var album = item.isAlbum() ? albumIndexes(job.selection, item.images().size()) : null;
                if (item.isAlbum() ? album == null : job.variant < 0 || job.variant >= item.variants().size())
                    throw new IOException("没有可保存的项目");
                transfer(item, job.variant, album, job.folder, job.pictures, job.movies);
            } catch (IOException | RuntimeException e) {
                app.main.post(() -> complete(this, null, cancelled ? "下载已取消" : PocketApp.safeError(e)));
            } finally {
                release();
            }
        }

        void cancel() {
            cancelled = true;
            synchronized (job) { job.notifyAll(); }
            // HttpURLConnection.disconnect can block while a worker is reading.
            var current = connection;
            if (current != null) java.util.concurrent.CompletableFuture.runAsync(current::disconnect);
        }

        private void checkCancel() throws InterruptedIOException {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("下载已取消");
        }

        private void acquire() throws InterruptedIOException {
            try {
                while (!slots.tryAcquire(250, java.util.concurrent.TimeUnit.MILLISECONDS)) checkCancel();
                holdingSlot = true;
                checkCancel();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("下载已取消");
            }
        }

        private void release() {
            if (holdingSlot) {
                holdingSlot = false;
                slots.release();
            }
        }

        private void awaitResume() throws InterruptedIOException {
            while (job.paused) {
                release();
                synchronized (job) {
                    try {
                        while (job.paused && !cancelled) job.wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new InterruptedIOException("下载已取消");
                    }
                }
                checkCancel();
                acquire();
            }
            checkCancel();
        }

        private File temp(String name){File f=new File(getCacheDir(),"video-"+name+"-"+System.nanoTime()+".part");temporary.add(f);return f;}
        private void transfer(MediaInfo item,int selected,int[] album,Uri folder,String pictures,String movies){
            PowerManager.WakeLock wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"pocket:download");wake.acquire(60*60_000L);
            Uri result = null;
            String resultMessage = "";
            String pendingKey = (folder == null ? "pending_media_list:" : "pending_documents:") + job.id;
            update("准备下载", -1);
            try{
                List<Saved> files=new ArrayList<>();
                if(album!=null){
                    int n=album.length;
                    for(int i=0;i<n;i++){
                        int index=album[i];
                        checkCancel();File file=temp("photo-"+index);
                        MediaInfo.Image entry=item.images().get(index);
                        String stage=(entry.isMotion()?"动态照片 ":"图片 ")+(i+1)+"/"+n;
                        if(entry.isMotion()){
                            mirrors(entry.motionVariants().get(0).urls(),file,item,stage,i*90/n,90/n);
                            // Live-photo clips may intentionally contain only a video track.
                            Mp4Check.validate(file,false);files.add(new Saved(file,"video/mp4","mp4",index));continue;
                        }
                        try {
                            mirrors(entry.urls(),file,item,stage,i*90/n,90/n);
                        } catch (IOException e) {
                            if (!"xhs".equals(item.platform()) || cancelled
                                    || e.getMessage() != null && e.getMessage().contains("HTTP 429")) throw e;
                            throw new IOException("第 " + (index + 1) + " 张小红书原图获取失败，请重新解析后重试", e);
                        }
                        android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();bounds.inJustDecodeBounds=true;
                        android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath(),bounds);
                        if(bounds.outWidth<=0||bounds.outHeight<=0||bounds.outMimeType==null)throw new IOException("第 "+(index+1)+" 张图片无效，本次保存已取消");
                        // Decode a small target to reject corrupt images without allocating a full 8K bitmap.
                        android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(file),(decoder,info,src)->{
                            int w=info.getSize().getWidth(),h=info.getSize().getHeight();float scale=Math.min(1f,128f/Math.max(w,h));
                            decoder.setTargetSize(Math.max(1,(int)(w*scale)),Math.max(1,(int)(h*scale)));
                        });
                        String mime=bounds.outMimeType;String ext=switch(mime){case "image/png"->"png";case "image/webp"->"webp";case "image/avif"->"avif";case "image/gif"->"gif";default->"jpg";};
                        files.add(new Saved(file,mime,ext,index));
                    }
                }else{
                    MediaInfo.Variant variant=item.variants().get(selected);File output=temp("complete");
                    if(!variant.segments().isEmpty()){
                        var parts=new ArrayList<File>();int n=variant.segments().size();
                        for(int i=0;i<n;i++){File part=temp("segment-"+i);mirrors(variant.segments().get(i),part,item,"视频分段 "+(i+1)+"/"+n,i*85/n,85/n);parts.add(part);}
                        update("正在无损合并视频分段",88);TrackMuxer.combine(parts,output,true,this::checkCancel);
                    }else if(!variant.audioUrls().isEmpty()){
                        File video=temp("picture-track"),audio=temp("sound-track");
                        mirrors(variant.urls(),video,item,"所选视频 · "+variant.label(),0,75);mirrors(variant.audioUrls(),audio,item,"音轨",75,12);
                        update("正在无损合并音视频",89);TrackMuxer.combine(List.of(video,audio),output,false,this::checkCancel);
                    }else mirrors(variant.urls(),output,item,"视频",0,90);
                    checkCancel();Mp4Check.validate(output);files.add(new Saved(output,"video/mp4","mp4",-1));
                }
                beginWriting();
                if(folder!=null&&app.pendingDocumentCleanup!=null)app.pendingDocumentCleanup.get();
                Uri parent=folder==null?null:DocumentsContract.buildDocumentUriUsingTree(folder,DocumentsContract.getTreeDocumentId(folder));
                long size=0;String name=safeName(item.title())+"_"+item.id().replaceAll("[^a-zA-Z0-9_-]","_")+"_"+System.currentTimeMillis()+"_"+job.id.substring(0,8);
                for(int i=0;i<files.size();i++){
                    awaitResume();Saved saved=files.get(i);size+=saved.file().length();
                    update("正在写入"+(folder==null?"系统相册 ":"文件夹 ")+(i+1)+"/"+files.size(),90+(i*9/files.size()));
                    String filename=name+(saved.albumIndex()>=0&&item.images().size()>1?
                            String.format(java.util.Locale.ROOT,"_%03d",saved.albumIndex()+1):"")+"."+saved.ext();
                    Uri uri=parent==null?createGalleryEntry(item,saved,filename,pictures,movies):createDocument(parent,saved,filename);
                    if(uri==null)throw new IOException("无法创建文件，请检查目录权限和剩余空间");
                    pending.add(uri);persistPending(pendingKey);
                    try(var in=new FileInputStream(saved.file());var out=getContentResolver().openOutputStream(uri,"w")){
                        if(out==null)throw new IOException("无法打开保存文件");byte[] bytes=new byte[65536];int n;
                        while((n=in.read(bytes))!=-1){checkCancel();out.write(bytes,0,n);}
                    }
                }
                awaitResume();
                if(parent==null){
                    var publication=new ArrayList<ContentProviderOperation>(pending.size());
                    for(Uri uri:pending)publication.add(ContentProviderOperation.newUpdate(uri)
                            .withValue(MediaStore.MediaColumns.IS_PENDING,0).withExpectedCount(1).build());
                    getContentResolver().applyBatch(MediaStore.AUTHORITY,publication);
                }
                Uri first=pending.get(0);long bytes=size;var all=new org.json.JSONArray();for(Uri uri:pending)all.put(uri.toString());
                String uris=all.toString();clearPending(pendingKey);result=first;
                String quality=item.isAlbum()?albumSummary(item,album):item.variants().get(selected).label();
                String savedMessage=folder==null?"已保存到相册":"已保存到所选文件夹";
                resultMessage = savedMessage + " · " + (item.isAlbum() ? quality + " · " : "") + MediaInfo.bytes(bytes);
                app.main.post(() -> {
                    app.remember(item, first, bytes, quality, uris, job.source, album, app.batch.replacedUri(job,album));
                    app.markSaved(item, album);
                });
            }catch(Exception e){
                for(Uri uri:pending)try{
                    if(folder==null)getContentResolver().delete(uri,null,null);
                    else DocumentsContract.deleteDocument(getContentResolver(),uri);
                }catch(Exception ignored){}
                if (!pending.isEmpty()) clearPending(pendingKey);
                resultMessage = cancelled ? "下载已取消" : PocketApp.safeError(e);
            } finally {
                for (File file : temporary) file.delete();
                if (wake.isHeld()) wake.release();
                Uri finished = result;
                String message = resultMessage;
                app.main.post(() -> complete(this, finished, message));
            }
        }

        private void beginWriting() throws InterruptedIOException {
            while (true) {
                awaitResume();
                synchronized (job) {
                    if (job.paused) continue;
                    job.writing = true;
                    return;
                }
            }
        }
        private Uri createGalleryEntry(MediaInfo item,Saved saved,String filename,String pictures,String movies){
            var values=new ContentValues();
            boolean image=saved.mime().startsWith("image/");
            values.put(MediaStore.MediaColumns.DISPLAY_NAME,filename);
            values.put(MediaStore.MediaColumns.MIME_TYPE,saved.mime());
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,image?pictures:movies);
            values.put(MediaStore.MediaColumns.IS_PENDING,1);
            if(item.isAlbum())values.put(image?MediaStore.Images.ImageColumns.DESCRIPTION:MediaStore.Video.VideoColumns.DESCRIPTION,item.description());
            var collection=image?MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY):
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            return getContentResolver().insert(collection,values);
        }
        private Uri createDocument(Uri parent,Saved saved,String filename)throws IOException{
            try{return DocumentsContract.createDocument(getContentResolver(),parent,saved.mime(),filename);}
            catch(SecurityException e){throw new IOException("文件夹授权已失效，请到设置重新选择",e);}
        }
        private static String albumSummary(MediaInfo item,int[] album){
            int motion=0;
            for(int index:album)if(item.images().get(index).isMotion())motion++;
            int still=album.length-motion;
            return motion==0?still+" 张图片":still==0?motion+" 段动态照片":still+" 张图片 · "+motion+" 段动态照片";
        }
        private void persistPending(String key)throws IOException{
            var array=new org.json.JSONArray();for(Uri uri:pending)array.put(uri.toString());
            if(!app.prefs().edit().putString(key,array.toString()).commit())throw new IOException("无法记录正在写入的文件");
        }
        private void clearPending(String key){app.prefs().edit().remove(key).commit();}
        private static String safeName(String text){String t=text.replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*]","_").trim();if(t.isEmpty())t="作品";return t.substring(0,t.offsetByCodePoints(0,Math.min(40,t.codePointCount(0,t.length()))));}
        private void mirrors(List<String> urls, File target, MediaInfo item, String stage, int base, int span) throws IOException {
            boolean debug = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
            MediaMirrors.download(urls, item.platform(), debug, this::awaitResume, url -> {
                var partial = new Partial();
                while (!stream(url, target, item, stage, base, span, partial)) awaitResume();
            });
        }

        private static final class Partial {
            long offset;
            String validator;
            String source;
        }

        private boolean stream(String url, File file, MediaInfo item, String stage, int base, int span, Partial partial) throws IOException {
            String current = url;
            URI previous = null;
            boolean debug = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
            for (int redirects = 0; redirects < 8; redirects++) {
                checkCancel();
                if (job.paused) return false;
                URI uri = NetworkTargets.mediaHop(current, item.platform(), debug, previous);
                HttpURLConnection c = (HttpURLConnection) uri.toURL().openConnection();
                connection = c;
                try {
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(25000);
                    c.setRequestProperty("User-Agent", HttpAccess.DESKTOP);
                    c.setRequestProperty("Referer", item.referer());
                    c.setRequestProperty("Accept-Encoding", "identity");
                    boolean resume = partial.offset > 0 && partial.validator != null && current.equals(partial.source);
                    if (resume) {
                        c.setRequestProperty("Range", "bytes=" + partial.offset + "-");
                        c.setRequestProperty("If-Range", partial.validator);
                    }
                    int code = c.getResponseCode();
                    if (code >= 300 && code < 400) {
                        String next = c.getHeaderField("Location");
                        if (next == null) throw new IOException("媒体缺少跳转地址");
                        previous = uri;
                        try { current = uri.resolve(next).toString(); }
                        catch (IllegalArgumentException badLocation) { throw new IOException("媒体跳转地址无效"); }
                        continue;
                    }
                    if (code == 429) throw new MediaMirrors.RateLimited();
                    String type = c.getContentType();
                    if (type != null && (type.contains("text/") || type.contains("json")))
                        throw new IOException("返回内容不是媒体，请登录 / 验证后重试");
                    long offset = 0;
                    long total = c.getContentLengthLong();
                    if (code == 206 && resume) {
                        var range = java.util.regex.Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)")
                                .matcher(java.util.Objects.toString(c.getHeaderField("Content-Range"), ""));
                        if (!range.matches() || Long.parseLong(range.group(1)) != partial.offset
                                || Long.parseLong(range.group(2)) != Long.parseLong(range.group(3)) - 1)
                            throw new IOException("服务器返回的断点范围无效");
                        offset = partial.offset;
                        total = Long.parseLong(range.group(3));
                    } else if (code != 200) {
                        throw new IOException("下载返回 HTTP " + code + "，请重新解析后重试");
                    }
                    if (total > MAX_BYTES) throw new IOException("单文件超过 2 GB，暂不支持");
                    if (offset == 0) {
                        String etag = c.getHeaderField("ETag");
                        partial.validator = etag != null && !etag.startsWith("W/") ? etag : c.getHeaderField("Last-Modified");
                        partial.source = current;
                        partial.offset = 0;
                    }
                    long started = android.os.SystemClock.elapsedRealtime();
                    long lastUpdate = 0;
                    try (var in = c.getInputStream(); var out = new FileOutputStream(file, offset > 0)) {
                        byte[] buffer = new byte[65536];
                        while (!job.paused) {
                            int n = in.read(buffer);
                            if (n < 0) break;
                            checkCancel();
                            if (job.paused) break;
                            out.write(buffer, 0, n);
                            partial.offset += n;
                            if (partial.offset > MAX_BYTES) throw new IOException("单文件超过 2 GB");
                            long now = android.os.SystemClock.elapsedRealtime();
                            if (now - lastUpdate >= 500) {
                                lastUpdate = now;
                                String size = MediaInfo.bytes(partial.offset);
                                long elapsed = now - started;
                                long seconds = total > 0 && elapsed >= 500
                                        ? remainingSeconds(total - partial.offset, partial.offset - offset, elapsed) : -1;
                                String eta = remainingLabel(seconds);
                                if (total < 0) eta = "剩余时间未知";
                                if (total > 0) size += " / " + MediaInfo.bytes(total);
                                int percent = total > 0 ? base + (int) Math.min(span, partial.offset * span / total) : -1;
                                // The current response may be one track or one item of a larger work.
                                long workSeconds = seconds <= 0 || percent >= 90 ? seconds
                                        : Math.round(seconds * (90d - percent) / Math.max(1, base + span - percent));
                                update(stage + " · " + size + " · " + eta, percent, workSeconds,
                                        base == 0 && total > 0 ? total : -1);
                            }
                        }
                        out.getFD().sync();
                    }
                    if (job.paused && (total < 0 || partial.offset != total)) return false;
                    if (partial.offset == 0 || total >= 0 && partial.offset != total)
                        throw new IOException("媒体下载不完整，请重新下载");
                    return true;
                } catch (IOException e) {
                    if (job.paused && !cancelled) return false;
                    throw e;
                } finally {
                    c.disconnect();
                    connection = null;
                }
            }
            throw new IOException("媒体跳转次数过多");
        }

        private void update(String message, int percent) {
            update(message, percent, -1, -1);
        }

        private void update(String message, int percent, long seconds, long transferBytes) {
            app.main.post(() -> {
                if (active.get(job.id) != this || cancelled || app.exiting || job.paused) return;
                if (transferBytes > 0) job.transferBytes = transferBytes;
                app.downloadProgress(job, message, percent, seconds);
                String status = job.paused ? "已暂停" : message;
                var notification = active.size() == 1
                        ? Notices.progress(DownloadService.this, job.title(), status, percent)
                        : Notices.progress(DownloadService.this, "轻存", "下载任务 " + active.size() + " 项", -1);
                Notices.notify(DownloadService.this, Notices.TRANSFER, notification);
            });
        }
    }

    static String remaining(long bytes, long received, long elapsedMillis) {
        return remainingLabel(remainingSeconds(bytes, received, elapsedMillis));
    }

    private static long remainingSeconds(long bytes, long received, long elapsedMillis) {
        if (bytes <= 0) return 0;
        if (received <= 0 || elapsedMillis <= 0) return -1;
        return Math.max(1L, (long) Math.ceil((double) bytes * elapsedMillis / received / 1000));
    }

    static String remainingLabel(long seconds) {
        if (seconds < 0) return "剩余时间估算中";
        if (seconds == 0) return "传输完成";
        if (seconds >= 3600) return "约剩 " + seconds / 3600 + " 小时 " + seconds % 3600 / 60 + " 分";
        if (seconds >= 60) return "约剩 " + seconds / 60 + " 分 " + seconds % 60 + " 秒";
        return "约剩 " + seconds + " 秒";
    }
}
