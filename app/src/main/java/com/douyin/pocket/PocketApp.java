package com.douyin.pocket;

import android.app.Application;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PocketApp extends Application {
    public final Handler main = new Handler(Looper.getMainLooper());
    public final ExecutorService io = Executors.newSingleThreadExecutor();
    final java.util.Map<String, DownloadTask> downloads = new java.util.LinkedHashMap<>();
    private final android.util.LruCache<String, String> resolvedLinks = new android.util.LruCache<>(128);
    final UpdateChecks updates = new UpdateChecks();
    private final ExecutorService updateWorker = Executors.newSingleThreadExecutor();
    final BatchDownloads batch = new BatchDownloads(this);
    android.net.Uri lastSavedUri;
    String lastSavedMessage = "";
    java.util.concurrent.Future<?> pendingDocumentCleanup;
    private final ArrayList<Runnable> observers = new ArrayList<>();
    private final ArrayList<android.app.Activity> resumedActivities = new ArrayList<>();
    private final WebResolver webResolver = new WebResolver();
    final LoginSessions sessions=new LoginSessions(this);
    public boolean loginActive;
    private int generation;
    public ShareLink link;
    public MediaInfo media;
    public boolean resolving, downloading, overlayRunning;
    public int downloadPercent = -1;
    public String error = "", downloadMessage = "", inputUrl = "";

    public static PocketApp of(Context c) { return (PocketApp)c.getApplicationContext(); }
    @Override public void onCreate() {
        super.onCreate(); Notices.channels(this);
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks(){
            public void onActivityCreated(android.app.Activity a,android.os.Bundle b){activities.add(a);}
            public void onActivityDestroyed(android.app.Activity a){
                activities.remove(a);
                if (a instanceof MainActivity) sessions.attachFavorites(favoriteHost());
            }
            public void onActivityStarted(android.app.Activity a){}
            public void onActivityResumed(android.app.Activity a){
                resumedActivities.add(a);
                if (a instanceof MainActivity) sessions.attachFavorites(a);
            }
            public void onActivityPaused(android.app.Activity a){resumedActivities.remove(a);}
            public void onActivityStopped(android.app.Activity a){}
            public void onActivitySaveInstanceState(android.app.Activity a,android.os.Bundle b){}
        });
        // Runs only when a new process is created: never touches an active download.
        var p = getSharedPreferences("pocket", MODE_PRIVATE);
          OverlayAppearance.migrateWidth(p);
        for (var entry : p.getAll().entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith("pending_media_list:") && !key.startsWith("pending_documents:")) continue;
            try {
                var list = new JSONArray((String) entry.getValue());
                for (int i = 0; i < list.length(); i++) {
                    var uri = android.net.Uri.parse(list.getString(i));
                    try {
                        if (key.startsWith("pending_documents:")) {
                            android.provider.DocumentsContract.deleteDocument(getContentResolver(), uri);
                        } else try (var cursor = getContentResolver().query(uri, new String[]{"is_pending"}, null, null, null)) {
                            if (cursor != null && cursor.moveToFirst() && cursor.getInt(0) == 1) getContentResolver().delete(uri, null, null);
                        }
                    } catch (Exception ignored) { }
                }
            } catch (Exception ignored) { }
            p.edit().remove(key).apply();
        }
        if ("抖音轻存".equals(p.getString(SAVE_ALBUM, "")))
            p.edit().putString(SAVE_ALBUM, "轻存").apply();
        try {
            JSONArray list=new JSONArray(p.getString("pending_media_list","[]"));
            for(int i=0;i<list.length();i++){
                var uri=android.net.Uri.parse(list.getString(i));
                try(var cursor=getContentResolver().query(uri,new String[]{"is_pending"},null,null,null)){
                    if(cursor!=null&&cursor.moveToFirst()&&cursor.getInt(0)==1)getContentResolver().delete(uri,null,null);
                }catch(Exception ignored){}
            }
            p.edit().remove("pending_media_list").apply();
        }catch(Exception ignored){}
        var incompleteDocuments = p.getString("pending_documents", "[]");
        if (!"[]".equals(incompleteDocuments)) pendingDocumentCleanup = io.submit(() -> {
            try {
                var documents = new JSONArray(incompleteDocuments);
                for (int i = 0; i < documents.length(); i++) {
                    try { android.provider.DocumentsContract.deleteDocument(getContentResolver(), android.net.Uri.parse(documents.getString(i))); }
                    catch (Exception ignored) { }
                }
            } catch (org.json.JSONException ignored) { }
            // The download service waits on this startup cleanup before creating custom files.
            p.edit().remove("pending_documents").commit();
        });
        String pending = p.getString("pending_media", "");
        if (!pending.isEmpty()) {
            try {
                var uri = android.net.Uri.parse(pending);
                try (var cursor = getContentResolver().query(uri, new String[]{"is_pending"}, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst() && cursor.getInt(0) == 1)
                        getContentResolver().delete(uri, null, null);
                }
            } catch (Exception ignored) { }
            p.edit().remove("pending_media").apply();
            downloadMessage = "上次下载被系统中断，请重新下载";
        }
        File[] parts = getCacheDir().listFiles((dir, name) -> name.startsWith("video-") && name.endsWith(".part"));
        if (parts != null) for (File f : parts) f.delete();
        scheduleCacheMaintenance();
    }

    private void scheduleCacheMaintenance() {
        main.postDelayed(() -> {
            try {
                if (!loginActive && !resolving && !sessions.checking() && LoginSessions.webCacheCleanupDue(this)) {
                    var cleaner = new android.webkit.WebView(this);
                    try { LoginSessions.trimWebCache(cleaner); }
                    finally { cleaner.destroy(); }
                }
            } catch (RuntimeException ignored) {
            }
            scheduleCacheMaintenance();
        }, 24 * 60 * 60_000L);
    }

    public void watch(Runnable r) { if (!observers.contains(r)) observers.add(r); }
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) PreviewImages.clearMemory();
    }
    public void unwatch(Runnable r) { observers.remove(r); }
    public void changed() { for (Runnable r : new ArrayList<>(observers)) r.run(); }

    void checkUpdates(UpdateChecks.Entry entry) {
        if (!UpdateFeed.APP.equals(getPackageName())
                || !updates.begin(entry, prefs().getBoolean(AppUpdates.AUTO, true))) return;
        // A slow release mirror must never block share parsing or saving media.
        updateWorker.execute(() -> {
            UpdateFeed result = null;
            long installed = Long.MAX_VALUE;
            try {
                installed = getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode();
                result = UpdateFeed.latest();
            } catch (Exception ignored) { }
            UpdateFeed feed = result;
            long version = installed;
            main.post(() -> {
                updates.finish(feed, version, prefs().getBoolean(AppUpdates.AUTO, true),
                        prefs().getInt(AppUpdates.SKIP, 0));
                changed();
            });
        });
    }

    void ignoreUpdate(int version) {
        prefs().edit().putInt(AppUpdates.SKIP, version).apply();
        updates.ignore(version);
        changed();
    }

    public static String clipboard(Context c) {
        // Call only when this UID owns input focus: Activity or focusable overlay panel.
        try {
            ClipboardManager cm = c.getSystemService(ClipboardManager.class);
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            StringBuilder text = new StringBuilder();
            for (int i=0; i<clip.getItemCount(); i++) {
                CharSequence part = clip.getItemAt(i).getText();
                if (part == null || part.length() == 0) continue;
                if (text.length() > 0) text.append('\n');
                text.append(part);
            }
            return text.toString();
        } catch (SecurityException e) { return ""; }
    }

    private record Request(String text, boolean force, boolean auto) {}
    private final java.util.ArrayDeque<Request> queue = new java.util.ArrayDeque<>();
    public boolean exiting;
    /** True when the current item came from the floating ball or Android share sheet. */
    public boolean autoFlow;
    boolean singleInPanel = true;
    /** Non-empty when the floating panel should expand and ask the user to decide. */
    public String attention = "";
    /** Variant pre-selected for manual choice, closest to the saved preference. */
    public int suggestedVariant;
    private int[] submittedAlbumIndexes;
    int[] submittedAlbumIndexes() {
        return submittedAlbumIndexes == null ? null : submittedAlbumIndexes.clone();
    }
    static final String PREF_RESOLUTION="pref_resolution", PREF_CODEC="pref_codec", AUTO_HIGHEST="auto_highest",
            SAVE_ALBUM="save_album", SAVE_ROOT="save_root", OVERLAY_ON_LAUNCH="overlay_on_launch",
            OVERLAY_LAUNCH_MODE="overlay_launch_mode";
    private static final String AUTO_DOWNLOAD = "floating_auto_download";
    static final String SAVE_TREE = "save_tree", SAVE_TREE_NAME = "save_tree_name";
    android.net.Uri saveTree(){
        String value=prefs().getString(SAVE_TREE,"");
        return value.isEmpty()?null:android.net.Uri.parse(value);
    }
    boolean customSavePath(){
        return saveTree()!=null||"dcim".equals(prefs().getString(SAVE_ROOT,"standard"))||!saveAlbum().equals("轻存");
    }
    static final int[] RESOLUTIONS={360,480,720,1080,1440,2160};
    static final String[] CODECS={"H.264","H.265","AV1"};
    static final long RESOLVE_TIMEOUT_MS=90_000L;
    public int queued() { return queue.size(); }
    android.app.Activity favoriteHost() {
        for (int i=activities.size()-1;i>=0;i--) {
            var a = activities.get(i);
            if (a instanceof MainActivity && !a.isFinishing() && !a.isDestroyed()) return a;
        }
        return null;
    }

    boolean hasResumedActivity() { return !resumedActivities.isEmpty(); }
    boolean wasSaved(MediaInfo info) { return info != null && prefs().contains("saved:" + info.key()); }
    boolean albumSelectionWasSaved(MediaInfo info, int[] selection) {
        if (info == null || selection.length == 0) return false;
        if (wasSaved(info)) return true;
        Set<String> saved = prefs().getStringSet("saved_slots:" + info.key(), Set.of());
        for (int index : selection) if (!saved.contains(Integer.toString(index))) return false;
        return true;
    }
    int requestGeneration() { return generation; }
    void beginBatch() { if (!resolving) generation++; }
    android.content.SharedPreferences prefs(){return getSharedPreferences("pocket",MODE_PRIVATE);}
    boolean autoDownload() { return prefs().getBoolean(AUTO_DOWNLOAD, true); }
    void setAutoDownload(boolean enabled) {
        var editor = prefs().edit().putBoolean(AUTO_DOWNLOAD, enabled);
        if (!enabled) editor.putBoolean(AUTO_HIGHEST, false);
        editor.apply();
        changed();
    }
    public boolean autoHighest() { return autoDownload() && prefs().getBoolean(AUTO_HIGHEST, true); }
    public int preferredResolution() { return prefs().getInt(PREF_RESOLUTION,1080); }
    public String preferredCodec() { return prefs().getString(PREF_CODEC,"H.264"); }
    public boolean overlayOnLaunch() { return prefs().getBoolean(OVERLAY_ON_LAUNCH,false); }
    public boolean overlayLaunchMode() { return prefs().getBoolean(OVERLAY_LAUNCH_MODE,false); }
    boolean startOverlay() {
        return startOverlay(false);
    }
    boolean startOverlay(boolean fromLauncher) {
        prefs().edit().putBoolean("overlay_wanted", true).apply();
        try {
            var intent = new android.content.Intent(this, OverlayService.class);
            if (fromLauncher) intent.setAction(OverlayService.LAUNCH);
            return startForegroundService(intent) != null;
        } catch (IllegalStateException | SecurityException e) {
            return false;
        }
    }
    public String saveAlbum() {
        String name=prefs().getString(SAVE_ALBUM,"轻存").replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*]","").trim();
        return name.isEmpty()||name.equals(".")||name.equals("..")?"轻存":name.substring(0,Math.min(40,name.length()));
    }
    /** MediaStore RELATIVE_PATH for a standard collection such as "Movies" or "Pictures". */
    public String relativeSavePath(String collection) {
        if("dcim".equals(prefs().getString(SAVE_ROOT,"standard")))return android.os.Environment.DIRECTORY_DCIM+"/"+saveAlbum();
        String base=collection==null||collection.isEmpty()?android.os.Environment.DIRECTORY_MOVIES:collection;
        return base+"/"+saveAlbum();
    }
    static int edge(MediaInfo.Variant v){return Math.min(v.width(),v.height());}
    static String codecName(String codec){
        String c=codec==null?"":codec.toLowerCase(java.util.Locale.ROOT);
        if(c.contains("264")||c.startsWith("avc"))return "H.264";
        if(c.contains("265")||c.contains("hevc")||c.startsWith("hvc")||c.startsWith("hev"))return "H.265";
        if(c.contains("av1")||c.startsWith("av01"))return "AV1";
        return codec==null||codec.isEmpty()?"默认":codec.toUpperCase(java.util.Locale.ROOT);
    }
    static String resolutionName(int edge){return edge<=0?"最高":edge+"p";}
    int atResolution(MediaInfo info,int resolution) {
        int first = -1;
        String codec = preferredCodec();
        for (int i=0;i<info.variants().size();i++) {
            var v = info.variants().get(i);
            if (edge(v)!=resolution) continue;
            if (first==-1) first=i;
            if (codec.equals(codecName(v.codec()))) return i;
        }
        return first;
    }

    int highestVariant(MediaInfo info) {
        if (info.isAlbum()) return 0;
        int highest = info.variants().stream().mapToInt(PocketApp::edge).max().orElse(0);
        return atResolution(info,highest);
    }
    /** Index to download automatically, or -1 when the exact preferred resolution and codec are missing. */
    public int autoVariant(MediaInfo info){
        if(info==null||info.isAlbum())return 0;
        if(info.variants().isEmpty())return -1;
        if (autoHighest()) return highestVariant(info);
        String codec=preferredCodec();int want=preferredResolution();
        int top=0;for(var v:info.variants())top=Math.max(top,edge(v));
        if(want<=0)want=top;
        for(int i=0;i<info.variants().size();i++){var v=info.variants().get(i);if(edge(v)==want&&codecName(v.codec()).equals(codec))return i;}
        return -1;
    }
    /** Closest available variant to the preference: nearest resolution (lower preferred), then codec. */
    public int closestVariant(MediaInfo info){
        if(info==null||info.variants().isEmpty())return 0;
        int exact=autoVariant(info);if(exact>=0)return exact;
        int want=preferredResolution();String codec=preferredCodec();int best=0;long bestScore=Long.MAX_VALUE;
        for(int i=0;i<info.variants().size();i++){
            var v=info.variants().get(i);int e=edge(v);
            long score=want<=0?-e*10L:(e<=want?(want-e)*10L:(e-want)*25L);
            if(!codecName(v.codec()).equals(codec))score+=5;
            if(score<bestScore){bestScore=score;best=i;}
        }
        return best;
    }
    public void submit(String text, boolean force) { submit(text,force,true); }
    boolean parseManually(ShareLink next, boolean force) {
        if ((resolving || downloading) && (next.url().equals(inputUrl)
                || link != null && next.key().equals(link.key()))) return true;
        if (resolving || downloading || batch.hasWork()) return batch.submitManual(next);
        submit(next.url(), force, false);
        return true;
    }

    /** Explicit parsing inside the app passes auto=false and always waits for a selection. */
    public void submit(String text, boolean force, boolean auto) {
        ShareLink next=ShareLink.extract(text);
        if(next==null){error="未找到抖音、小红书或B站作品链接";changed();return;}
        exiting=false;
        if(!force && next.url().equals(inputUrl) && (resolving || downloading || media!=null&&!media.expired())){
            if (!resolving && !downloading && auto != autoFlow) {
                singleInPanel = auto;
                autoFlow = auto;
                if (auto) {
                    generation++;
                    downloadMessage = "";
                    resolved(media, "", false, true);
                } else changed();
            } else if (auto && !autoDownload() && !resolving && !downloading && attention.isEmpty()) {
                generation++;
                downloadMessage = "";
                singleInPanel = true;
                resolved(media, "", false, true);
            }
            return;
        }
        if(resolving || downloading){
            if(next.url().equals(inputUrl)||queue.stream().anyMatch(r->r.text().equals(next.url())))return;
            if(queue.size()>=20){error="等待队列已满，请等当前下载完成";changed();return;}
            queue.add(new Request(next.url(),force,auto));changed();return;
        }
        singleInPanel = auto;
        int token=++generation;
        lastSavedUri = null;
        webResolver.cancel();link=next;inputUrl=next.url();media=null;error="";downloadMessage="";attention="";autoFlow=auto;resolving=true;changed();
        main.postDelayed(()->{
            if(token!=generation||!resolving)return;
            webResolver.cancel();resolved(null,"解析超时，请检查网络后重试",force,auto);
        },RESOLVE_TIMEOUT_MS);
        io.execute(()->{
            PlatformResolver.Result result=null;String failure="";
            try{result=PlatformResolver.resolve(next);}catch(Exception e){failure=safeError(e);}
            var resolved=result;String problem=failure;
            main.post(()->{
                if(token!=generation||!resolving)return;
                ShareLink target=resolved==null?next:resolved.link();
                if(resolved!=null && resolved.media()!=null){link=target;resolved(resolved.media(),"",force,auto);return;}
                if(target.videoId().isEmpty()||problem.contains("频繁")||problem.contains("受限")
                        ||problem.contains("B站暂未提供可用的下载线路")){
                    resolved(null,problem.isEmpty()?"无法展开分享链接，请重新复制完整分享文案":problem,force,auto);return;
                }
                link=target;
                webResolver.start(this,target,(info,message)->{if(token==generation&&resolving)resolved(info,message,force,auto);});
            });
        });
    }
    private void resolved(MediaInfo info,String message,boolean force,boolean auto){
        if (media != info) submittedAlbumIndexes = null;
        resolving=false;media=info;error=message==null?"":message;attention="";
        if(info==null){
            if(error.isEmpty())error="解析失败，请重试";
            changed();nextQueued();return;
        }
        recordSource(ShareLink.fromUrl(inputUrl),info.key());
        rememberLink(ShareLink.fromUrl(inputUrl), info.key());
        rememberLink(link, info.key());
        suggestedVariant=closestVariant(info);
        if(!auto){
            if (info.images().size() > 1) attention = "请选择要保存的项目";
            changed();awaitChoice(info);return;
        }
        if(info.qualityLimited() || info.needsBiliLogin()){
            attention=info.qualityNotice().isEmpty()?"请选择当前可用画质":info.qualityNotice();
            changed();Notices.ready(this,info);awaitChoice(info);return;
        }
        if (!autoDownload() || info.images().size() > 1) {
            attention = info.isAlbum() ? "请选择要保存的项目" : "请选择画质";
            changed();
            awaitChoice(info);
            return;
        }
        if(!force && wasSaved(info)){
            downloadMessage="此作品已保存，已跳过重复下载";changed();nextQueued();return;
        }
        int variant=autoVariant(info);
        if(variant<0){
            attention=info.variants().isEmpty()?"没有可下载的视频版本":"没有 "+resolutionName(preferredResolution())+" · "+preferredCodec()+"，请选择画质";
            changed();Notices.ready(this,info);awaitChoice(info);return;
        }
        startDownload(variant);
    }
    /** A result waiting for the user never blocks the queue beyond its link expiry. */
    private void awaitChoice(MediaInfo info){
        main.postDelayed(()->{if(media==info&&!downloading&&!resolving&&!queue.isEmpty()){attention="";nextQueued();}},
            Math.max(1000L,10*60_000L-(System.currentTimeMillis()-info.resolvedAt())));
    }
    /** Drops the current result (for example a pending choice) and continues with the queue. */
    public void skipCurrent(){
        if(downloading)return;
        if(resolving){cancelResolve();return;}
        media=null;attention="";error="";downloadMessage="";changed();nextQueued();
    }
    public void startDownload(int variant){startDownload(variant,null);}
    public void startDownload(int variant,int[] albumIndexes){
        if(media==null||downloading||exiting)return;
        if(albumIndexes!=null&&albumIndexes.length==0){error="请至少选择一项";changed();return;}
        try{
            getSystemService(android.app.NotificationManager.class).cancel(Notices.READY);
            submittedAlbumIndexes = albumIndexes == null ? null : albumIndexes.clone();
            downloading=true;attention="";error="";downloadPercent=-1;downloadMessage="准备下载";
            if (enqueueDownload(media, variant, albumIndexes, true) == null) throw new IllegalStateException();
            changed();
        }
        catch(Exception e){downloading=false;error="未能启动下载，请保持悬浮面板展开后点重试";changed();nextQueued();}
    }
    DownloadTask enqueueDownload(MediaInfo info, int variant, int[] selection, boolean single) {
        return enqueueDownload(info,variant,selection,single,ShareLink.fromUrl(inputUrl));
    }

    DownloadTask enqueueDownload(MediaInfo info, int variant, int[] selection, boolean single, ShareLink source) {
        if (exiting || activeDownload(info.key()) != null) return null;
        var task = new DownloadTask(this, info, variant, selection, single, source);
        downloads.put(task.id, task);
        lastSavedUri = null;
        try {
            if (!DownloadService.addToRunningService(task))
                startForegroundService(new android.content.Intent(this, DownloadService.class).putExtra("task", task.id));
            if (downloadCancelled(info.key())) prefs().edit().remove("cancelled_download:" + info.key()).apply();
            return task;
        } catch (RuntimeException e) {
            downloads.remove(task.id);
            return null;
        }
    }

    DownloadTask activeDownload(String workKey) {
        for (var task : downloads.values()) if (task.media.key().equals(workKey)) return task;
        return null;
    }

    String resolvedKey(ShareLink input) {
        String key = input.workKey();
        String current = resolvedLinks.get(key);
        return current != null ? current : prefs().getString("cancelled_link:" + key, key);
    }

    void recordSource(ShareLink input, String workKey) {
        if (input == null || !workKey.startsWith(input.platform()+":")) return;
        prefs().edit().putString("share_url:"+workKey,input.url()).apply();
    }

    void rememberLink(ShareLink input, String workKey) {
        if (input == null || input.workKey().equals(workKey)) return;
        String key = input.workKey();
        resolvedLinks.put(key, workKey);
        if (downloadCancelled(workKey))
            prefs().edit().putString("cancelled_link:" + key, workKey).apply();
    }

    boolean downloadCancelled(String workKey) {
        return prefs().getBoolean("cancelled_download:" + workKey, false);
    }

    void markDownloadCancelled(DownloadTask task) {
        task.userCancelled = true;
        String key = task.media.key();
        var edit = prefs().edit().putBoolean("cancelled_download:" + key, true);
        for (var alias : resolvedLinks.snapshot().entrySet()) {
            if (!alias.getKey().equals(key) && alias.getValue().equals(key))
                edit.putString("cancelled_link:" + alias.getKey(), key);
        }
        edit.apply();
        changed();
    }

    void togglePause(DownloadTask task) {
        if (downloads.get(task.id) != task) return;
        setPaused(task, !task.paused);
        changed();
    }

    private void setPaused(DownloadTask task, boolean paused) {
        synchronized (task) {
            if (task.writing) return;
            task.paused = paused;
            task.remainingSeconds = -1;
            task.transferring = false;
            if (!task.paused) task.message = "等待继续下载";
            task.notifyAll();
        }
        if (task.single) downloadMessage = task.paused ? "已暂停" : task.message;
    }

    void downloadProgress(DownloadTask task, String message, int percent, long seconds) {
        task.message = message;
        task.progress = percent;
        task.transferring = true;
        task.remainingSeconds = seconds;
        if (task.single) {
            downloadMessage = task.paused ? "已暂停" : message;
            downloadPercent = percent;
        }
        changed();
    }

    void downloadFinished(DownloadTask task, android.net.Uri uri, String message) {
        downloads.remove(task.id);
        if (task.single) {
            downloading = false;
            downloadPercent = -1;
            downloadMessage = message;
              if (task.userCancelled && uri == null && media == task.media && !media.isAlbum()) media = null;
            error = uri != null || "下载已取消".equals(message) ? "" : message;
            if (uri != null && link != null) {
                batch.singleSaved(link, task, uri, message);
                // Keep album selection available for saving other items.
                if (media == task.media && !task.media.isAlbum()) media = null;
            }
            nextQueued();
        } else batch.finished(task, uri, message);
        if (uri != null) {
            if (task.userCancelled) prefs().edit().remove("cancelled_download:" + task.media.key()).apply();
            showSaved(uri);
            if (!exiting) Notices.saved(this, lastSavedMessage);
        } else if (!exiting && !"下载已取消".equals(message)) Notices.result(this, "下载失败", message, null);
        changed();
    }

    void showSaved(android.net.Uri uri) {
        lastSavedUri = uri;
        lastSavedMessage = android.provider.MediaStore.AUTHORITY.equals(uri.getAuthority())
                ? "已保存到相册" : "已保存到所选文件夹";
    }

    android.net.Uri savedFile(String key) {
        String saved = prefs().getString("saved_file:" + key, "");
        var file = readableFile(saved);
        if (file != null) return file;
        var records = history();
        for (int i = 0; i < records.length(); i++) {
            var record = records.optJSONObject(i);
            if (record == null) continue;
            String mediaKey = record.optString("platform", "douyin") + ":" + record.optString("id");
            if (!key.equals(mediaKey)) continue;
            file = readableFile(record.optString("uri"));
            if (file != null) return file;
        }
        return null;
    }

    private android.net.Uri readableFile(String value) {
        if (value.isEmpty()) return null;
        var uri = android.net.Uri.parse(value);
        if (!"content".equals(uri.getScheme())) return null;
        try (var descriptor = getContentResolver().openFileDescriptor(uri, "r")) {
            return descriptor == null ? null : uri;
        } catch (java.io.IOException | RuntimeException ignored) {
            return null;
        }
    }

    void markSaved(MediaInfo info, int[] albumIndexes) {
            var prefs = prefs();
            var edit = prefs.edit();
            String slotsKey = "saved_slots:" + info.key();
            if (albumIndexes == null || albumIndexes.length == info.images().size()) {
                edit.putLong("saved:" + info.key(), System.currentTimeMillis());
                if (info.isAlbum()) edit.remove(slotsKey);
            } else if (!wasSaved(info)) {
                Set<String> saved = new HashSet<>(prefs.getStringSet(slotsKey, Set.of()));
                for (int index : albumIndexes) saved.add(Integer.toString(index));
                edit.putStringSet(slotsKey, saved);
            }
            edit.apply();
    }
    private void nextQueued(){
        main.postDelayed(()->{if(!exiting&&!resolving&&!downloading&&!queue.isEmpty()){Request request=queue.remove();submit(request.text(),request.force(),request.auto());}},500);
    }
    public void exitApp(){
        exiting=true;queue.clear();batch.suspend();cancelResolve();sessions.cancelAll();
        for (DownloadTask task : downloads.values()) setPaused(task, true);
        getSharedPreferences("pocket",MODE_PRIVATE).edit().putBoolean("overlay_wanted",false).apply();
        stopService(new android.content.Intent(this,OverlayService.class));
        var notifications = getSystemService(android.app.NotificationManager.class);
        notifications.cancel(Notices.BUBBLE);
        notifications.cancel(Notices.READY);
        notifications.cancel(Notices.RESULT);
        for(var activity:new java.util.ArrayList<>(activities))activity.finishAndRemoveTask();
        BubbleTile.refresh(this);
    }
    private final java.util.ArrayList<android.app.Activity> activities=new java.util.ArrayList<>();
    public void cancelResolve() { boolean was=resolving; ++generation; webResolver.cancel(); resolving = false; changed(); if(was)nextQueued(); }
    public static String safeError(Exception e) {
        String text = e.getMessage();
        if (text == null) text = "网络请求失败，请检查网络后重试";
        text = text.replaceAll("https?://[^\\s]+", "[媒体地址]");
        return text.substring(0, Math.min(180, text.length()));
    }

    public boolean overlayAllowed() { return Settings.canDrawOverlays(this); }
    public JSONArray history() {
        try { return new JSONArray(getSharedPreferences("pocket", MODE_PRIVATE).getString("history", "[]")); }
        catch (Exception ignored) { return new JSONArray(); }
    }
    public void remember(MediaInfo item, android.net.Uri uri, long size, String quality) { remember(item,uri,size,quality,new JSONArray().put(uri.toString()).toString()); }
    public void remember(MediaInfo item, android.net.Uri uri, long size, String quality,String uris) {
        remember(item,uri,size,quality,uris,null,null,null);
    }

    void remember(MediaInfo item, android.net.Uri uri, long size, String quality,String uris,ShareLink source,int[] album,String replacedUri) {
        String mime = null;
        try { mime = getContentResolver().getType(uri); }
        catch (RuntimeException ignored) { }
        JSONArray out = new JSONArray();
        try {
            out.put(new JSONObject().put("id", item.id()).put("title", item.title()).put("uri", uri.toString()).put("uris",new JSONArray(uris)).put("description",item.description())
                    .put("mime",mime).put("platform",item.platform()).put("size", size).put("quality", quality).put("time", System.currentTimeMillis()));
            SavedSource.attach(out.getJSONObject(0),source,album,item);
            JSONArray old = history();
            if (replacedUri != null) old = SavedHistory.without(old,Set.of(replacedUri));
            for (int i = 0; i < Math.min(old.length(), 29); i++) out.put(old.get(i));
        } catch (org.json.JSONException ignored) { return; }
        var editor = prefs().edit().putString("history", out.toString());
        if (item.images().size() <= 1) editor.putString("saved_file:" + item.key(), uri.toString());
        editor.apply();
    }
}
