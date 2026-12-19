package com.douyin.pocket;

import android.animation.ValueAnimator;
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
    private final LibraryGrid grid;
    private final EditText search;
    private final LibraryEmptyState empty;
    private boolean loaded;
    private final View searchBox;
    private final LibrarySelection.SelectAllButton selectAll;
    private final LinearLayout selectionPill;
    private final ImageButton removeButton;
    private final ValueAnimator expansion = new ValueAnimator();
    private float expanded;
    private final TextView shareButton;
    private boolean toolbarShown, filesShown;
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
    private final LibraryMenu actions;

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
        Ui.insets(host,root,0,1280);
        header = Ui.row(host);
        actions = new LibraryMenu(host,this,header);
        header.setClipChildren(false);
        root.addView(header,-1,dp(48));
        tabs = Ui.row(host);
        var area = new FrameLayout(host);
        var controls = new LibraryControls(root,tabs,area,78);
        // Keep partially scrolled rows inside the viewport, below the fixed tabs.
        area.setClipChildren(true);
        // Tile transitions draw into their scene root's overlay. Keep it below the search bar.
        var content = new FrameLayout(host);
        area.addView(content,-1,-1);
        grid = new LibraryGrid(host,new HistorySelection());
        grid.mosaic(mosaic);
        grid.setHorizontalSpacing(dp(16));
        grid.setVerticalSpacing(dp(16));
        grid.setClipToPadding(false);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        grid.setPadding(0,0,0,dp(Ui.wide(host) ? 16 : 104));
        grid.setVerticalScrollBarEnabled(false);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setSelector(android.R.color.transparent);
        grid.setAdapter(tiles);
        grid.setOnItemClickListener((p,v,i,id) -> {
            if (i < 0 || i >= visible.size()) return;
            Item item = visible.get(i);
            if (!selecting) { SavedMedia.open(host,item.uri); return; }
            if (!selected.add(item.uri)) selected.remove(item.uri);
            showSelection();
        });
        content.addView(grid,-1,-1);
        empty = new LibraryEmptyState(host);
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
        controls.add(box,14);
        footer = Ui.row(host);
        footer.setVisibility(View.GONE);
        footer.setClipChildren(false);
        footer.setClipToPadding(false);
        selectionPill = Ui.row(host);
        selectionPill.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        Ui.floatingSurface(selectionPill);
        selectionPill.setClipToOutline(true);
        footer.addView(selectionPill,dp(48),dp(48));
        selectAll = new LibrarySelection.SelectAllButton(host,this::toggleAll,false);
        selectionPill.addView(selectAll,dp(48),dp(48));
        removeButton = Ui.iconAction(host,R.drawable.ic_clear_link,"移除记录",() -> {
            if (selecting && !selected.isEmpty()) confirm(Set.copyOf(selected));
        });
        selectionPill.addView(removeButton,dp(48),dp(48));
        footer.addView(new View(host),new LinearLayout.LayoutParams(0,1,1));
        shareButton = Ui.heading(host,"分享",16);
        shareButton.setGravity(Gravity.CENTER);
        shareButton.setSingleLine(true);
        shareButton.setContentDescription("分享");
        var glyph = host.getDrawable(R.drawable.ic_share_out).mutate();
        glyph.setTint(Ui.ink(host));
        shareButton.setCompoundDrawablesRelativeWithIntrinsicBounds(glyph,null,null,null);
        shareButton.setCompoundDrawablePadding(dp(10));
        shareButton.setPadding(dp(20),0,dp(20),0);
        Ui.floatingSurface(shareButton);
        UiMotion.press(shareButton,.97f);
        shareButton.setOnClickListener(v -> {
            if (selecting) share(new LinkedHashSet<>(selected));
        });
        footer.addView(shareButton,-2,dp(48));
        expansion.setInterpolator(new android.view.animation.PathInterpolator(.26f,.06f,.2f,1f));
        expansion.addUpdateListener(anim -> drawExpansion((float)anim.getAnimatedValue()));
        drawExpansion(0);
        footer.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            // Keep both groups apart when narrow screens or large fonts don't fit the label.
            boolean compact = r-l < dp(96+12+72) + shareButton.getPaint().measureText("分享");
            if (compact != (shareButton.length()==0)) {
                shareButton.setText(compact ? "" : "分享");
                int pad = dp(compact ? 13 : 20);
                shareButton.setPadding(pad,0,pad,0);
                shareButton.setCompoundDrawablePadding(compact ? 0 : dp(10));
            }
        });
        controls.add(footer,12);
        setContentView(root);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::back);
    }

    private final class HistorySelection implements LibraryGrid.Selection {
        public boolean enabled(int i) { return true; }
        public boolean selected(int i) { return selected.contains(visible.get(i).uri); }
        public boolean setSelected(int i,boolean add) {
            var uri = visible.get(i).uri;
            return add ? selected.add(uri) : selected.remove(uri);
        }
        public void begin() { if (!selecting) select(true); }
        public void changed() { showSelection(); }
        public void longPress(View cell,int i) {
            if (selecting) {
                setSelected(i,!selected(i));
                changed();
            } else showActions(cell,i);
        }
    }

    private void showActions(View v,int i) {
        var item = visible.get(i);
        int request = ++menuRequest;
        reader.execute(() -> {
            boolean available = SavedMedia.available(app,item.uri);
            host.runOnUiThread(() -> {
                if (request != menuRequest || !isShowing() || selecting || !v.isAttachedToWindow()
                        || !(v.getTag() instanceof TileState state) || !state.item.equals(item)) return;
                var one = Set.of(item.uri);
                var menu = actions.menu();
                if (available) {
                    actions.option(menu,R.drawable.ic_open,"打开",() -> SavedMedia.open(host,item.uri));
                    actions.option(menu,R.drawable.ic_export_copy,"再次保存",() -> export(one));
                    actions.option(menu,R.drawable.ic_share_out,"分享",() -> share(one));
                } else actions.option(menu,R.drawable.ic_refresh,"重新下载",() -> redownload(item));
                actions.option(menu,R.drawable.ic_select,"选择",() -> { selected.add(item.uri); select(true); });
                actions.option(menu,R.drawable.ic_clear_link,"从最近保存中移除",() -> confirm(one));
                showMenu(v,menu);
            });
        });
    }

    private void redownload(Item item) {
        if (item.original.link() == null) {
            Toast.makeText(host,"旧记录缺少分享链接，请重新粘贴原链接",Toast.LENGTH_LONG).show();
        } else if (!app.batch.redownload(item.original)) {
            Toast.makeText(host,"作品已在下载任务中或队列已满",Toast.LENGTH_SHORT).show();
        } else closePage();
    }

    private int dp(int n) { return Ui.dp(host,n); }

    record State(boolean pictures, String platform, boolean newest, String query,
                 boolean selecting, List<Uri> selected, int first) {}
    private int restorePosition;

    State state() {
        return new State(pictures,platform,newest,search.getText().toString(),selecting,
                List.copyOf(selected),grid.getFirstVisiblePosition());
    }

    void restore(State state) {
        pictures = state.pictures();
        platform = state.platform();
        newest = state.newest();
        search.setText(state.query());
        selecting = state.selecting();
        selected.addAll(state.selected());
        restorePosition = state.first();
    }

    @Override public void show() {
        super.show();
        drawBars();
        refresh();
    }

    @Override public void dismiss() {
        grid.endStroke();
        expansion.cancel();
        filesShown = false;
        drawExpansion(0);
        generation++;
        menuRequest++;
        snapshot = null;
        actions.close();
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
        if (!loaded) empty.loading("正在读取保存记录…");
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
                loaded = true;
                items = result;
                if (!grid.deferWhileHeld(this::filter)) filter();
            });
        });
    }

    private void filter() {
        grid.endStroke();
        menuRequest++;
        String q = search.getText().toString().strip().toLowerCase(Locale.ROOT);
        List<Item> before = List.copyOf(visible);
        visible.clear();
        for (var item : items) {
            if (item.image == pictures && (platform.isEmpty() || platform.equals(item.source))
                    && item.keywords.contains(q)) visible.add(item);
        }
        if (!newest) Collections.reverse(visible);
        selected.retainAll(visible.stream().map(Item::uri).collect(java.util.stream.Collectors.toList()));
        if (!before.equals(visible)) {
            if (before.isEmpty() || visible.isEmpty())
                UiMotion.change((ViewGroup)grid.getParent(),null,grid,empty);
            else UiMotion.change((ViewGroup)grid.getParent(),Tile.class);
        }
        if (visible.isEmpty() && loaded) {
            String type = pictures ? "图片" : "视频";
            if (!q.isEmpty() || !platform.isEmpty()) empty.noMatches(!q.isEmpty(),type);
            else empty.show(pictures ? R.drawable.ic_image : R.drawable.ic_video,
                    "还没有保存"+type,"通过轻存保存的"+type+"会显示在这里。");
        }
        drawBars();
        tiles.notifyDataSetChanged();
        grid.setSelection(Math.max(0,Math.min(restorePosition,visible.size()-1)));
        restorePosition = 0;
    }

    private void select(boolean enabled) {
        if (!enabled) grid.endStroke();
        menuRequest++;
        selecting = enabled;
        UiMotion.enter(header,0);
        if (!enabled) selected.clear();
        else host.getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(search.getWindowToken(),0);
        drawBars();
        showSelection(true);
    }

    private void toggleAll() {
        if (!selecting || visible.isEmpty()) return;
        boolean clear = selected.size() == visible.size();
        selected.clear();
        if (!clear) for (var item : visible) selected.add(item.uri);
        showSelection(true);
    }

    private String title() {
        return selecting ? selected.isEmpty() ? "选择项目" : "已选择 "+selected.size()+" 项" : "最近保存";
    }

    // Update just the marks while dragging. Recreating the tiles would reload thumbnails.
    private void showSelection() { showSelection(false); }

    private void showSelection(boolean stagger) {
        updateActions();
        if (header.getChildAt(1) instanceof TextView label && !title().contentEquals(label.getText())) {
            label.setText(title());
            if (!grid.holding()) UiMotion.enter(label,3);
        }
        for (int i=0; i<grid.getChildCount(); i++) {
            if (grid.getChildAt(i) instanceof Tile tile && tile.getTag() instanceof TileState state)
                tile.mark(state.item,true,stagger ? LibrarySelection.delay(i) : 0);
        }
    }

    private void drawBars() {
        header.removeAllViews();
        tabs.removeAllViews();
        var back = Ui.iconAction(host,R.drawable.ic_back,"返回",this::back);
        Ui.floatingSurface(back);
        back.setVisibility(selecting ? View.INVISIBLE : View.VISIBLE);
        header.addView(back);
        var label = Ui.heading(host,title(),16);
        label.setGravity(Gravity.CENTER);
        label.setAccessibilityHeading(true);
        header.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        var more = Ui.iconAction(host,selecting ? R.drawable.ic_close : R.drawable.ic_more,
                selecting ? "取消选择" : "更多操作",this::back);
        Ui.floatingSurface(more);
        if (!selecting) more.setOnClickListener(v -> {
            var menu = actions.menu();
            actions.option(menu,mosaic ? R.drawable.ic_rows : R.drawable.ic_tiles,
                    mosaic ? "以列表形式查看" : "以网格形式查看",() -> {
                mosaic = !mosaic;
                UiMotion.enter(grid,6);
                app.prefs().edit().putBoolean("library_grid",mosaic).apply();
                filter();
            });
            actions.option(menu,R.drawable.ic_filter,platform.isEmpty() ? "筛选" : "筛选 · "+platform,() -> {
                var filters = actions.menu();
                actions.option(filters,R.drawable.ic_sites,"全部平台",platform.isEmpty(),() -> { platform=""; filter(); });
                for (String key : LoginSessions.PLATFORMS) {
                    String name = LoginSessions.name(key);
                    actions.option(filters,Ui.platformIcon(key),name,platform.equals(name),() -> { platform=name; filter(); });
                }
                actions.option(filters,R.drawable.ic_history,newest ? "最早保存优先" : "最近保存优先",() -> { newest=!newest; filter(); });
                showMenu(v,filters);
            });
            actions.option(menu,R.drawable.ic_select,"选择",() -> select(true));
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
        grid.mosaic(mosaic);
        updateActions();
    }

    private void updateActions() {
        if (toolbarShown != selecting) {
            toolbarShown = selecting;
            LibrarySelection.swapBar(searchBox,!selecting);
            LibrarySelection.swapBar(footer,selecting);
        }
        boolean show = selecting && !selected.isEmpty();
        if (filesShown != show) {
            filesShown = show;
            expansion.cancel();
            float target = show ? 1f : 0f;
            if (UiMotion.canAnimate((View)footer.getParent()) && expanded != target) {
                // Reverse from the displayed width when taps or drag selection change direction.
                expansion.setFloatValues(expanded,target);
                expansion.setDuration(Math.max(90,Math.round((show ? 320 : 265)*Math.abs(target-expanded))));
                expansion.start();
            } else drawExpansion(target);
        }
        boolean full = !visible.isEmpty() && selected.size()==visible.size();
        String hint = full ? "取消全选" : "全选";
        selectAll.setContentDescription(hint);
        selectAll.setTooltipText(hint);
        UiMotion.enabled(selectAll,!visible.isEmpty(),.55f);
        selectAll.showFull(full);
    }

    private void drawExpansion(float value) {
        expanded = value;
        // Keep the left control at its natural size and reveal its neighbour under one outline.
        var params = selectionPill.getLayoutParams();
        int width = dp(48) + Math.round(dp(48)*value);
        if (params.width != width) {
            params.width = width;
            selectionPill.setLayoutParams(params);
        }
        float reveal = Math.max(0,(value-.46f)/.54f);
        removeButton.setVisibility(reveal > 0 ? View.VISIBLE : View.INVISIBLE);
        removeButton.setAlpha(reveal);
        removeButton.setTranslationX(-dp(8)*(1-reveal));
        removeButton.setEnabled(filesShown && value >= .9f);
        shareButton.setVisibility(value > 0 ? View.VISIBLE : View.INVISIBLE);
        shareButton.setAlpha(value);
        shareButton.setTranslationY(dp(12)*(1-value));
        shareButton.setEnabled(filesShown && value >= .9f);
    }

    private void showMenu(View anchor,LinearLayout box) {
        menuRequest++;
        actions.showMenu(anchor,box);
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
        if (files.isEmpty() || confirmation != null) return;
        String subject = files.size() == 1 ? "这条记录" : "这 " + files.size() + " 条记录";
        var dialog = new Confirmation(host,"从最近保存中移除",
                subject + "移除后无法恢复。手机里的原文件会保留。");
        confirmation = dialog;
        dialog.setOnDismissListener(d -> { if (confirmation == dialog) confirmation = null; });
        dialog.action("移除",Ui.Tone.DESTRUCTIVE,() -> {
            if (!purge(files)) {
                Toast.makeText(host,"移除失败，请重试",Toast.LENGTH_SHORT).show();
                return;
            }
            selecting = false;
            selected.clear();
            items = items.stream().filter(item -> !files.contains(item.uri)).collect(java.util.stream.Collectors.toList());
            filter();
            refresh();
        });
        dialog.cancelButton();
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

    private record TileState(Item item,boolean grid,int width) {
        boolean matches(Item current,boolean mosaic,int size) {
            return current.equals(item) && grid==mosaic && size==width;
        }
    }

    private final class Tile extends LibrarySelection.Tile {
        View labels;
        Tile() { super(SavedLibrary.this.host,SavedLibrary.this.mosaic); }

        void mark(Item item,boolean animate,int delay) {
            boolean chosen = selecting && selected.contains(item.uri);
            if (!setChoice(selecting,chosen,animate,delay)) return;
            if (labels != null) labels.setPadding(dp(14),dp(6),dp(selecting ? 42 : 4),dp(6));
            setContentDescription(item.title+(chosen ? "，已选择" : ""));
        }
    }

    private final class Tiles extends BaseAdapter {
        public int getCount() { return visible.size(); }
        public Item getItem(int i) { return visible.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i,View old,ViewGroup parent) {
            var item = getItem(i);
            if (old instanceof Tile tile && old.getTag() instanceof TileState state
                    && state.matches(item,mosaic,grid.getWidth())) {
                tile.mark(item,tile.isAttachedToWindow(),0);
                return tile;
            }
            var cell = new Tile();
            cell.setTransitionName("file:"+item.uri.hashCode());
            cell.setTag(new TileState(item,mosaic,grid.getWidth()));
            var row = Ui.row(host);
            var cover = new ImageView(host);
            cover.setBackground(Ui.shape(Ui.soft(host),mosaic ? 24 : 13,host));
            cover.setClipToOutline(true);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            int side = mosaic ? Math.max(dp(64),grid.getColumnWidth()) : dp(50);
            row.addView(cover,mosaic ? -1 : side,side);
            if (!mosaic) {
                var labels = Ui.column(host);
                cell.labels = labels;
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
            cell.finishContent();
            cell.mark(item,false,0);
            return cell;
        }
    }
}
