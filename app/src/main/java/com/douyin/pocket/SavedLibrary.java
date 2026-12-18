package com.douyin.pocket;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.*;
import java.util.*;
import java.util.concurrent.Executors;
import org.json.JSONArray;

/** Local saved files. All actions on history leave the underlying media intact. */
final class SavedLibrary extends UiMotion.PageDialog {
    private record Item(Uri uri, String title, String source, String keywords, long time, boolean image, SavedSource original) {}
    private static final java.util.concurrent.ExecutorService reader = Executors.newSingleThreadExecutor();
    private final Activity host;
    private final PocketApp app;
    private final LinearLayout header, tabs, footer;
    private final GridView grid;
    private final EditText search;
    private final TextView empty;
    private final View searchBox;
    private final Set<Uri> selected = new LinkedHashSet<>();
    private final List<Item> visible = new ArrayList<>();
    private final Tiles tiles = new Tiles();
    private List<Item> items = List.of();
    private boolean pictures, selecting, newest = true, mosaic;
    private String platform = "";
    private boolean exporting;
    private String snapshot;
    private int generation, menuRequest;
    private Dialog confirmation;
    private PopupWindow popup;

    SavedLibrary(Activity activity, PocketApp app) {
        super(activity);
        this.host = activity;
        this.app = app;
        mosaic = app.prefs().getBoolean("library_grid",true);
        var root = Ui.column(host);
        root.setBackgroundColor(Ui.dark(host) ? Ui.bg(host) : 0xfffafafa);
        root.setFocusableInTouchMode(true);
        root.setClipToPadding(false);
        root.setClipChildren(false);
        Ui.insets(host, root);
        header = Ui.row(host);
        header.setClipChildren(false);
        root.addView(header,-1,dp(48));
        tabs = Ui.row(host);
        root.addView(tabs,-1,dp(78));
        var area = new FrameLayout(host);
        // Keep partially scrolled rows inside the viewport, below the fixed tabs.
        area.setClipChildren(true);
        // Tile transitions draw into their scene root's overlay. Keep it below the search bar.
        var content = new FrameLayout(host);
        area.addView(content,-1,-1);
        grid = new GridView(host);
        grid.setNumColumns(mosaic ? 2 : 1);
        grid.setHorizontalSpacing(dp(16));
        grid.setVerticalSpacing(dp(16));
        grid.setClipToPadding(false);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        grid.setPadding(0,0,0,dp(92));
        grid.setVerticalScrollBarEnabled(false);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setSelector(android.R.color.transparent);
        grid.setAdapter(tiles);
        grid.setOnItemClickListener((p,v,i,id) -> {
            Item item = visible.get(i);
            if (!selecting) { SavedMedia.open(host,item.uri); return; }
            if (!selected.add(item.uri)) selected.remove(item.uri);
            drawBars();
            tiles.notifyDataSetChanged();
        });
        grid.setOnItemLongClickListener((p,v,i,id) -> {
            if (selecting) return false;
            var item = visible.get(i);
            int request = ++menuRequest;
            reader.execute(() -> {
                boolean available = SavedMedia.available(app,item.uri);
                host.runOnUiThread(() -> {
                    if (request != menuRequest || !isShowing() || selecting || !v.isAttachedToWindow()
                            || !(v.getTag() instanceof TileState state) || !state.item.equals(item)) return;
                    var one = Set.of(item.uri);
                    var menu = menu();
                    if (available) {
                        option(menu,"打开",() -> SavedMedia.open(host,item.uri));
                        option(menu,"保存副本",() -> export(one));
                        option(menu,"分享",() -> share(one));
                    } else option(menu,"重新下载",() -> redownload(item));
                    option(menu,"选择",() -> { selected.add(item.uri); select(true); });
                    option(menu,"从最近保存中移除",() -> confirm(one));
                    showMenu(v,menu);
                });
            });
            return true;
        });
        content.addView(grid,-1,-1);
        empty = Ui.text(host,"",15,Ui.muted(host));
        empty.setGravity(Gravity.CENTER);
        content.addView(empty,-1,-1);
        grid.setEmptyView(empty);
        root.addView(area,new LinearLayout.LayoutParams(-1,0,1));
        var box = Ui.row(host);
        searchBox = box;
        Ui.floatingSurface(box);
        search = new EditText(host);
        search.setSingleLine();
        search.setHint("搜索最近保存");
        search.setHintTextColor(Ui.muted(host));
        search.setTextColor(Ui.ink(host));
        search.setTextSize(15);
        search.setBackground(null);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        box.addView(Ui.iconAction(host,R.drawable.ic_search,"搜索",() -> {
            search.requestFocus();
            host.getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(search,0);
        }));
        box.addView(search,new LinearLayout.LayoutParams(0,-1,1));
        var clear = Ui.iconAction(host,R.drawable.ic_close,"清空搜索",() -> search.setText(""));
        box.addView(clear);
        clear.setVisibility(View.GONE);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int i,int count,int after) {}
            public void onTextChanged(CharSequence s,int i,int before,int count) {
                UiMotion.visible(clear,s.length()>0);
                filter();
            }
            public void afterTextChanged(Editable s) {}
        });
        var searchLayout = new FrameLayout.LayoutParams(-1,dp(48),Gravity.BOTTOM);
        searchLayout.setMargins(dp(14),0,dp(14),dp(16));
        area.addView(box,searchLayout);
        footer = Ui.row(host);
        footer.setVisibility(View.GONE);
        footer.setClipChildren(false);
        var actions = new FrameLayout.LayoutParams(-1,dp(48),Gravity.BOTTOM);
        actions.setMargins(dp(12),0,dp(12),dp(16));
        area.addView(footer,actions);
        setContentView(root);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::back);
    }

    private void redownload(Item item) {
        if (item.original.link() == null) {
            Toast.makeText(host,"旧记录缺少分享链接，请重新粘贴原链接",Toast.LENGTH_LONG).show();
        } else if (!app.batch.redownload(item.original)) {
            Toast.makeText(host,"作品已在下载任务中或队列已满",Toast.LENGTH_SHORT).show();
        } else closePage();
    }

    private int dp(int n) { return Ui.dp(host,n); }

    @Override public void show() {
        super.show();
        drawBars();
        refresh();
    }

    @Override public void dismiss() {
        generation++;
        menuRequest++;
        snapshot = null;
        if (popup != null) popup.dismiss();
        if (confirmation != null) confirmation.dismiss();
        selecting = false;
        selected.clear();
        if (search.length() > 0) search.setText("");
        search.clearFocus();
        super.dismiss();
    }

    private void back() {
        if (selecting) select(false);
        else closePage();
    }

    void refresh() {
        if (!isShowing()) return;
        String data = app.prefs().getString("history","[]");
        if (data.equals(snapshot)) return;
        snapshot = data;
        int ticket = ++generation;
        empty.setText("正在读取保存记录…");
        reader.execute(() -> {
            var result = new ArrayList<Item>();
            var seen = new HashSet<String>();
            try {
                var records = new JSONArray(data);
                for (int i=0; i<records.length(); i++) {
                    var record = records.optJSONObject(i);
                    if (record == null) continue;
                    String title = record.optString("title","作品");
                    String source = LoginSessions.name(record.optString("platform","douyin"));
                    String key = record.optString("platform","douyin")+":"+record.optString("id");
                    String lastLink = app.prefs().getString("share_url:"+key,"");
                    var files = SavedHistory.files(record);
                    for (int k=0; k<files.length(); k++) {
                        Uri uri = Uri.parse(files.optString(k));
                        if (!"content".equals(uri.getScheme()) || !seen.add(uri.toString())) continue;
                        String mime = null;
                        try { mime = app.getContentResolver().getType(uri); }
                        catch (RuntimeException ignored) {}
                        if (mime == null || !mime.startsWith("image/") && !mime.startsWith("video/"))
                            mime = record.optString("mime","");
                        boolean image = mime.startsWith("image/") || uri.toString().contains("/images/");
                        var original = SavedSource.read(record,uri.toString(),image,lastLink);
                        if (original.slot() >= 0 && record.optJSONObject("imageSlots") != null)
                            image = record.optJSONObject("imageSlots").optBoolean(uri.toString(),image);
                        String label = title + (files.length()>1 ? " · " + (k+1) : "");
                        result.add(new Item(uri,label,source,(label+" "+source+" "+record.optString("description")
                                +" "+record.optString("quality")).toLowerCase(Locale.ROOT),record.optLong("time"),image,original));
                    }
                }
            } catch (org.json.JSONException ignored) {}
            host.runOnUiThread(() -> {
                if (ticket != generation || !isShowing()) return;
                items = result;
                filter();
            });
        });
    }

    private void filter() {
        menuRequest++;
        String q = search.getText().toString().strip().toLowerCase(Locale.ROOT);
        List<Item> before = List.copyOf(visible);
        visible.clear();
        for (var item : items) {
            if (item.image == pictures && (platform.isEmpty() || platform.equals(item.source))
                    && item.keywords.contains(q)) visible.add(item);
        }
        if (!newest) Collections.reverse(visible);
        selected.retainAll(visible.stream().map(Item::uri).toList());
        String message = !q.isEmpty() || !platform.isEmpty() ? "没有找到匹配的内容" :
                pictures ? "还没有保存图片" : "还没有保存视频";
        if (!before.equals(visible)) {
            if (before.isEmpty() || visible.isEmpty())
                UiMotion.change((ViewGroup)grid.getParent(),null,grid,empty);
            else UiMotion.change((ViewGroup)grid.getParent(),Tile.class);
        } else if (visible.isEmpty() && !message.contentEquals(empty.getText()) && UiMotion.canAnimate(empty)) {
            UiMotion.enter(empty,4);
        }
        empty.setText(message);
        drawBars();
        tiles.notifyDataSetChanged();
        grid.setSelection(0);
    }

    private void select(boolean enabled) {
        selecting = enabled;
        UiMotion.change((ViewGroup)grid.getParent(),SelectionMark.class);
        UiMotion.enter(header,0);
        if (!enabled) selected.clear();
        else host.getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(search.getWindowToken(),0);
        drawBars();
        tiles.notifyDataSetChanged();
    }

    private void drawBars() {
        header.removeAllViews();
        tabs.removeAllViews();
        boolean wasShowing = footer.getVisibility()==View.VISIBLE;
        var back = Ui.iconAction(host,R.drawable.ic_back,"返回",this::back);
        Ui.floatingSurface(back);
        back.setVisibility(selecting ? View.INVISIBLE : View.VISIBLE);
        header.addView(back);
        String title = selecting ? selected.isEmpty() ? "选择项目" : "已选择 "+selected.size()+" 项" : "最近保存";
        var label = Ui.heading(host,title,16);
        label.setGravity(Gravity.CENTER);
        label.setAccessibilityHeading(true);
        header.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        var more = Ui.iconAction(host,selecting ? R.drawable.ic_close : R.drawable.ic_more,
                selecting ? "取消选择" : "更多操作",this::back);
        Ui.floatingSurface(more);
        if (!selecting) more.setOnClickListener(v -> {
            var menu = menu();
            option(menu,mosaic ? "以列表形式查看" : "以网格形式查看",() -> {
                mosaic = !mosaic;
                UiMotion.enter(grid,6);
                app.prefs().edit().putBoolean("library_grid",mosaic).apply();
                filter();
            });
            option(menu,platform.isEmpty() ? "筛选" : "筛选 · "+platform,() -> {
                var filters = menu();
                option(filters,"全部平台",() -> { platform=""; filter(); });
                for (String key : LoginSessions.PLATFORMS) {
                    String name = LoginSessions.name(key);
                    option(filters,name,() -> { platform=name; filter(); });
                }
                option(filters,newest ? "最早保存优先" : "最近保存优先",() -> { newest=!newest; filter(); });
                showMenu(v,filters);
            });
            option(menu,"选择",() -> select(true));
            showMenu(v,menu);
        });
        header.addView(more);
        for (boolean image : new boolean[]{false,true}) {
            var tab = Ui.action(host,image ? "图片" : "视频",false,() -> {
                if (image == pictures) return;
                pictures = image;
                selected.clear();
                filter();
                UiMotion.pop(tabs.getChildAt(image ? 1 : 0));
            });
            tab.setBackground(Ui.shape(image==pictures ? Ui.accent(host) : 0,22,host));
            tab.setTextColor(image==pictures ? Ui.onAccent(Ui.accent(host)) : Ui.muted(host));
            tab.setSelected(image==pictures);
            tab.setTextSize(15);
            tab.setPadding(dp(18),0,dp(18),0);
            tabs.addView(tab,new LinearLayout.LayoutParams(-2,dp(44)));
        }
        int columns = mosaic ? 2 : 1;
        if (grid.getNumColumns() != columns) grid.setNumColumns(columns);
        boolean show = selecting && !selected.isEmpty();
        if ((searchBox.getVisibility()==View.VISIBLE) == selecting || show != wasShowing)
            UiMotion.change((ViewGroup)searchBox.getParent(),null,searchBox,footer);
        searchBox.setVisibility(selecting ? View.GONE : View.VISIBLE);
        if (show == wasShowing) return;
        if (!show) {
            footer.setVisibility(View.GONE);
            return;
        }
        footer.removeAllViews();
        footer.setVisibility(View.VISIBLE);
        var remove = Ui.iconAction(host,R.drawable.ic_clear_link,"移除记录",() -> confirm(Set.copyOf(selected)));
        var copy = Ui.iconAction(host,R.drawable.ic_export_copy,"保存副本",() -> export(Set.copyOf(selected)));
        footer.addView(Ui.pairedActions(remove,copy));
        footer.addView(new View(host),new LinearLayout.LayoutParams(0,1,1));
        var share = Ui.heading(host,"分享",16);
        share.setGravity(Gravity.CENTER);
        share.setSingleLine(true);
        share.setMinWidth(dp(106));
        var glyph = host.getDrawable(R.drawable.ic_share_out).mutate();
        glyph.setTint(Ui.ink(host));
        share.setCompoundDrawablesRelativeWithIntrinsicBounds(glyph,null,null,null);
        share.setCompoundDrawablePadding(dp(10));
        share.setPadding(dp(20),0,dp(20),0);
        Ui.floatingSurface(share);
        share.setBackground(Ui.shape(Ui.cardColor(host),24,host));
        UiMotion.press(share,.97f);
        share.setOnClickListener(v -> share(new LinkedHashSet<>(selected)));
        footer.addView(share,-2,dp(48));
    }

    private LinearLayout menu() {
        var box = Ui.column(host);
        box.setPadding(0,dp(8),0,dp(8));
        return box;
    }

    private TextView option(LinearLayout box,String title,Runnable action) {
        var row = Ui.text(host,title,15,Ui.ink(host));
        row.setPadding(dp(20),dp(12),dp(18),dp(12));
        int icon = title.startsWith("以列表") ? R.drawable.ic_rows : title.startsWith("以网格") ? R.drawable.ic_tiles :
                title.startsWith("筛选") ? R.drawable.ic_filter : title.equals("选择") ? R.drawable.ic_select :
                title.equals("分享") ? R.drawable.ic_share_out : title.startsWith("从最近") ? R.drawable.ic_clear_link :
                title.equals("重新下载") ? R.drawable.ic_refresh :
                title.equals("保存副本") ? R.drawable.ic_export_copy : 0;
        if (icon != 0) {
            var glyph = host.getDrawable(icon).mutate();
            glyph.setTint(title.startsWith("从最近") ? 0xffd43d39 : Ui.ink(host));
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(glyph,null,null,null);
            row.setCompoundDrawablePadding(dp(16));
        }
        UiMotion.press(row,.975f);
        row.setOnClickListener(v -> { popup.dismiss(); action.run(); });
        box.addView(row,-1,-2);
        return row;
    }

    private void showMenu(View anchor,LinearLayout box) {
        menuRequest++;
        if (popup != null && popup.isShowing()) popup.dismiss();
        View decor = getWindow().getDecorView();
        var frame = new android.graphics.Rect();
        decor.getWindowVisibleDisplayFrame(frame);
        int[] origin = new int[2], location = new int[2];
        decor.getLocationOnScreen(origin);
        anchor.getLocationOnScreen(location);
        if (!frame.intersect(origin[0],origin[1],origin[0]+decor.getWidth(),origin[1]+decor.getHeight())) return;
        frame.inset(dp(10),dp(10));
        if (frame.isEmpty()) return;
        int width = Math.min(dp(206),frame.width());
        box.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.UNSPECIFIED);
        int height = Math.min(box.getMeasuredHeight(),frame.height());
        int below = location[1] + (anchor.getParent()==header ? 0 : anchor.getHeight()+dp(6));
        int above = location[1] - dp(6) - height;
        boolean up = below + height > frame.bottom && location[1] - frame.top > frame.bottom - below;
        int top = Math.max(frame.top,Math.min(up ? above : below,frame.bottom-height));
        int left = Math.max(frame.left,Math.min(location[0]+anchor.getWidth()-width,frame.right-width));
        var scroll = new ScrollView(host);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(box,-1,-2);
        popup = new PopupWindow(scroll,width,height,true);
        popup.setBackgroundDrawable(Ui.shape(Ui.cardColor(host),22,host));
        popup.setElevation(dp(14));
        popup.setOutsideTouchable(true);
        popup.setAnimationStyle(0);
        popup.setEnterTransition(null);
        popup.setExitTransition(android.animation.ValueAnimator.areAnimatorsEnabled()
                ? new android.transition.Fade().setDuration(120) : null);
        decor.getLocationInWindow(location);
        popup.showAtLocation(decor,Gravity.TOP|Gravity.LEFT,left-origin[0]+location[0],top-origin[1]+location[1]);
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        scroll.setPivotY(up ? height : 0);
        scroll.setScaleY(.85f);
        scroll.setAlpha(0);
        scroll.animate().alpha(1).scaleY(1).setDuration(175).start();
    }

    private void share(Set<Uri> files) {
        if (files.isEmpty()) return;
        var streams = new ArrayList<>(files);
        String type = pictures ? "image/*" : "video/*";
        var send = new Intent(streams.size()==1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE)
                .setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (streams.size()==1) send.putExtra(Intent.EXTRA_STREAM,streams.get(0));
        else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM,streams);
        var clip = new android.content.ClipData("轻存",new String[]{type},
                new android.content.ClipData.Item(streams.get(0)));
        for (int i=1; i<streams.size(); i++) clip.addItem(new android.content.ClipData.Item(streams.get(i)));
        send.setClipData(clip);
        try { host.startActivity(Intent.createChooser(send,"分享")); }
        catch (RuntimeException e) { Toast.makeText(host,"无法分享所选文件",Toast.LENGTH_SHORT).show(); }
    }

    // Export only user-selected local media, publishing each copy after it finishes.
    private void export(Set<Uri> files) {
        if (exporting || files.isEmpty()) return;
        exporting = true;
        boolean images = pictures;
        Toast.makeText(host,"正在保存到下载文件夹",Toast.LENGTH_SHORT).show();
        reader.execute(() -> {
            int copied = 0;
            var resolver = app.getContentResolver();
            for (Uri file : files) {
                Uri target = null;
                try {
                    String mime = resolver.getType(file);
                    if (mime == null || !mime.startsWith(images ? "image/" : "video/"))
                        mime = images ? "image/jpeg" : "video/mp4";
                    String ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
                    var metadata = new android.content.ContentValues();
                    metadata.put("_display_name","轻存_"+System.currentTimeMillis()+"_"+copied+(ext==null?"":"."+ext));
                    metadata.put("mime_type",mime);
                    metadata.put("relative_path",android.os.Environment.DIRECTORY_DOWNLOADS+"/轻存");
                    metadata.put("is_pending",1);
                    target = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,metadata);
                    if (target == null) continue;
                    try (var in = resolver.openInputStream(file); var out = resolver.openOutputStream(target)) {
                        if (in == null || out == null || in.transferTo(out)==0) throw new java.io.IOException();
                    }
                    metadata.clear();
                    metadata.put("is_pending",0);
                    if (resolver.update(target,metadata,null,null)!=1) throw new java.io.IOException();
                    copied++;
                } catch (java.io.IOException | RuntimeException failure) {
                    if (target != null) try { resolver.delete(target,null,null); } catch (RuntimeException ignored) {}
                }
            }
            String result = "已保存 "+copied+"/"+files.size()+" 项到下载文件夹";
            host.runOnUiThread(() -> {
                exporting = false;
                Toast.makeText(app,result,Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void confirm(Set<Uri> files) {
        var dialog = new Dialog(host,Ui.dark(host) ? R.style.PocketDarkSheet : R.style.SheetTheme);
        dialog.getWindow().setWindowAnimations(android.R.style.Animation_Dialog);
        confirmation = dialog;
        var box = Ui.column(host);
        box.setPadding(dp(22),dp(24),dp(22),dp(14));
        box.setBackground(Ui.shape(Ui.cardColor(host),28,host));
        box.addView(Ui.heading(host,"移除 "+files.size()+" 项记录？",20));
        Ui.gap(box,10);
        box.addView(Ui.text(host,"移除后无法恢复记录，手机里的原文件会保留。",14,Ui.muted(host)));
        Ui.gap(box,16);
        var delete = Ui.button(host,"移除",true,() -> {
            dialog.dismiss();
            if (!purge(files)) {
                Toast.makeText(host,"移除失败，请重试",Toast.LENGTH_SHORT).show();
                return;
            }
            selecting = false;
            selected.clear();
            items = items.stream().filter(item -> !files.contains(item.uri)).toList();
            filter();
            refresh();
        });
        delete.setBackground(Ui.shape(0xffbf2929,24,host));
        delete.setTextColor(0xffffffff);
        box.addView(delete);
        box.addView(Ui.button(host,"取消",false,dialog::dismiss));
        dialog.setContentView(box);
        dialog.show();
    }

    private boolean purge(Set<Uri> targets) {
        try {
            var paths = new HashSet<String>();
            for (Uri target : targets) paths.add(target.toString());
            var out = SavedHistory.without(app.history(),paths);
            app.prefs().edit().putString("history",out.toString()).apply();
        } catch (org.json.JSONException e) { return false; }
        return true;
    }

    private record TileState(Item item,boolean grid,boolean choosing,boolean chosen,int width) {
        boolean matches(Item current,boolean mosaic,boolean selecting,boolean checked,int size) {
            return current.equals(item) && grid==mosaic && choosing==selecting && chosen==checked && size==width;
        }
    }

    private final class Tile extends FrameLayout {
        Tile() { super(SavedLibrary.this.host); }
    }

    private final class SelectionMark extends ImageView {
        SelectionMark() { super(SavedLibrary.this.host); }
    }

    private final class Tiles extends BaseAdapter {
        public int getCount() { return visible.size(); }
        public Item getItem(int i) { return visible.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i,View old,ViewGroup parent) {
            var item = getItem(i);
            if (old != null && old.getTag() instanceof TileState state && state.matches(item, mosaic,
                    selecting, selected.contains(item.uri), grid.getWidth())) return old;
            var cell = new Tile();
            cell.setTransitionName("file:"+item.uri.hashCode());
            UiMotion.press(cell,.975f);
            cell.setTag(new TileState(item,mosaic,selecting,selected.contains(item.uri),grid.getWidth()));
            boolean chosen = selected.contains(item.uri);
            cell.setContentDescription(item.title+(chosen ? "，已选择" : ""));
            var row = Ui.row(host);
            var cover = new ImageView(host);
            cover.setBackground(Ui.shape(Ui.soft(host),mosaic ? 24 : 13,host));
            cover.setClipToOutline(true);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            int side = mosaic ? Math.max(dp(64),grid.getColumnWidth()) : dp(50);
            row.addView(cover,mosaic ? -1 : side,side);
            if (!mosaic) {
                var labels = Ui.column(host);
                labels.setPadding(dp(14),dp(6),dp(selecting ? 38 : 4),dp(6));
                var title = Ui.heading(host,item.title,15);
                title.setMaxLines(2);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                labels.addView(title);
                var date = android.text.format.DateFormat.format("M月d日",item.time);
                labels.addView(Ui.text(host,item.source+" · "+date,13,Ui.muted(host)));
                row.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
            }
            cell.addView(row,-1,-2);
            ImageView play = null;
            if (mosaic && !item.image) {
                play = new ImageView(host);
                play.setImageResource(R.drawable.ic_play_file);
                play.setScaleType(ImageView.ScaleType.FIT_CENTER);
                play.setBackground(Ui.shape(0x66000000,16,host));
                var lp = new FrameLayout.LayoutParams(dp(28),dp(28),Gravity.BOTTOM|Gravity.START);
                lp.setMarginStart(dp(10)); lp.bottomMargin = dp(10);
                cell.addView(play,lp);
            }
            SavedMedia.thumbnail(cover,item.uri,item.image,play);
            if (selecting) {
                var mark = new SelectionMark();
                int accent = Ui.accent(host);
                if (chosen) {
                    mark.setImageResource(R.drawable.ic_checked);
                    mark.setImageTintList(android.content.res.ColorStateList.valueOf(
                            Ui.onAccent(accent)));
                }
                mark.setBackground(chosen ? Ui.shape(accent,12,host) :
                        Ui.outline(0xffe9e9e9,0xffbcbcbc,12,host));
                var lp = new FrameLayout.LayoutParams(dp(24),dp(24),Gravity.END|(mosaic ? Gravity.TOP : Gravity.CENTER_VERTICAL));
                lp.setMarginEnd(dp(16)); lp.topMargin = mosaic ? dp(16) : 0;
                cell.addView(mark,lp);
                if (old != null && old.getTag() instanceof TileState prev && prev.item().uri().equals(item.uri)
                        && prev.choosing() && prev.chosen() != chosen) UiMotion.pop(mark);
                if (chosen && mosaic) {
                    var border = Ui.shape(0,24,host);
                    border.setStroke(dp(2),accent);
                    cell.setForeground(border);
                }
            }
            return cell;
        }
    }
}
