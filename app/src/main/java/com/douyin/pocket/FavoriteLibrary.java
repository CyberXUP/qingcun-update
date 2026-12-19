package com.douyin.pocket;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** The grid observes the last complete snapshot while a worker checks for changes. */
final class FavoriteLibrary extends UiMotion.PageDialog {
    private final Activity host;
    private final PocketApp app;
    private final SettingsUi menu;
    private final LinearLayout header, tabs, folder, searchBox, footer, message;
    private final TextView folderTitle, status;
    private final View arrow;
    private final EditText search;
    private final Button download;
    private final SelectAllButton selectAll;
    private final FavoriteDownloads transfers;
    private android.app.Dialog confirmation;
    private boolean checkingSaved;
    private final Runnable transferChange = this::transferChanged;
    private final ProgressBar spinner;
    private final GridView grid;
    private final Tiles tiles = new Tiles();
    private final List<Favorites.Video> items = new ArrayList<>(), visible = new ArrayList<>();
    private final LinkedHashMap<String,ShareLink> selected = new LinkedHashMap<>();
    private List<Favorites.Folder> folders = List.of();
    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor();
    private Future<?> job;
    private FavoriteSource source;
    private final LibraryMenu actions;
    private static final String[] FILTERS = {"全部视频","未下载","下载中","已下载"};
    private int filterMode;
    private boolean hasSnapshot;
    private final Runnable refilter = () -> { if (isShowing() && filterMode != 0) filter(false); };
    private String platform;
    private int ticket, index, accountRevision;
    private final Runnable accountChange = this::accountChanged;
    private boolean busy, more, selecting, loginPending, failed, fillingSelection;


    FavoriteLibrary(Activity activity, PocketApp app) {
        super(activity);
        host = activity;
        this.app = app;
        transfers = new FavoriteDownloads(app,this::filesChanged);
        platform = app.sessions.state("bili").loggedIn() && !app.sessions.state("douyin").loggedIn()
                ? Favorites.BILI : Favorites.DOUYIN;
        String last = app.prefs().getString("favorites_platform",platform);
        if (Favorites.BILI.equals(last) || Favorites.DOUYIN.equals(last)) platform = last;
        var root = Ui.column(host);
        menu = new SettingsUi(host,root);
        root.setBackgroundColor(menu.background());
        root.setFocusableInTouchMode(true);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        Ui.insets(host,root);
        header = Ui.row(host);
        actions = new LibraryMenu(host,this,header);
        header.setClipChildren(false);
        root.addView(header,-1,dp(48));
        tabs = Ui.row(host);
        root.addView(tabs,-1,dp(76));
        folder = Ui.row(host);
        folder.setGravity(Gravity.CENTER_VERTICAL|Gravity.END);
        folder.setFocusable(true);
        folderTitle = Ui.heading(host,"",15);
        folderTitle.setSingleLine();
        folderTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        folder.addView(folderTitle,new LinearLayout.LayoutParams(0,-2,1));
        folderTitle.setGravity(Gravity.END);
        arrow = menu.folderArrow();
        folder.addView(arrow,dp(24),dp(24));
        folder.setOnClickListener(v -> {
            if (folders.isEmpty()) return;
            hideKeyboard();
            menu.folders(folder,arrow,folders.stream().map(Favorites.Folder::name).toArray(String[]::new),
                    index,i -> {
                        if (i == index) return;
                        index = i;
                        resetSelection();
                        clearSearch();
                        sync(false);
                    });
        });
        UiMotion.press(folder,.98f);
        status = Ui.text(host,"",13,Ui.muted(host));
        status.setGravity(Gravity.CENTER);
        status.setPadding(0,0,0,dp(10));
        status.setVisibility(View.GONE);
        root.addView(status,-1,-2);

        var area = new FrameLayout(host);
        root.addView(area,new LinearLayout.LayoutParams(-1,0,1));
        grid = new GridView(host);
        grid.setNumColumns(2);
        grid.setHorizontalSpacing(dp(16));
        grid.setVerticalSpacing(dp(16));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        grid.setVerticalScrollBarEnabled(false);
        grid.setSelector(android.R.color.transparent);
        grid.setPadding(0,0,0,dp(92));
        grid.setClipToPadding(false);
        grid.setAdapter(tiles);
        grid.setOnItemClickListener((parent,cell,i,id) -> {
            if (i < 0 || i >= visible.size()) return;
            var video = visible.get(i);
            if (transfers.active(video.link())) {
                var task = transfers.task(video.link());
                if (task != null && !task.writing && !task.userCancelled) app.togglePause(task);
                return;
            }
            if (selecting) toggle(video);
            else {
                try { host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(video.link().url()))); }
                catch (android.content.ActivityNotFoundException e) { toast("没有可打开视频的应用"); }
            }
        });
        grid.setOnItemLongClickListener((parent,cell,i,id) -> {
            if (i >= 0 && i < visible.size() && (!selecting || transfers.active(visible.get(i).link())))
                showActions(cell,visible.get(i));
            return true;
        });
        spinner = new ProgressBar(host);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.ink(host)));
        spinner.setVisibility(View.GONE);
        message = Ui.column(host);
        message.setGravity(Gravity.CENTER);
        var pull = new PullArea();
        pull.addView(grid,-1,-1);
        pull.addView(message,-1,-1);
        pull.addView(spinner,new FrameLayout.LayoutParams(dp(28),dp(28),Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        area.addView(pull,-1,-1);
        searchBox = Ui.row(host);
        Ui.floatingSurface(searchBox);
        search = new EditText(host);
        search.setSingleLine();
        search.setHint("搜索收藏夹");
        search.setTextColor(Ui.ink(host));
        search.setHintTextColor(Ui.muted(host));
        search.setTextSize(15);
        search.setBackground(null);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchBox.addView(Ui.iconAction(host,R.drawable.ic_search,"搜索",() -> {
            search.requestFocus();
            host.getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(search,0);
        }));
        searchBox.addView(search,new LinearLayout.LayoutParams(0,-1,1));
        var clear = Ui.iconAction(host,R.drawable.ic_close,"清空搜索",this::clearSearch);
        clear.setVisibility(View.GONE);
        searchBox.addView(clear);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int i,int count,int after) {}
            public void onTextChanged(CharSequence s,int i,int before,int count) {
                UiMotion.visible(clear,s.length()>0);
                filter(true);
            }
            public void afterTextChanged(Editable s) {}
        });
        footer = Ui.row(host);
        footer.setClipChildren(false);
        footer.setVisibility(View.GONE);
        selectAll = new SelectAllButton();
        footer.addView(selectAll,dp(48),dp(48));
        footer.addView(new View(host),new LinearLayout.LayoutParams(0,1,1));
        download = Ui.action(host,"下载",true,this::submit);
        download.setTextSize(15);
        var glyph = host.getDrawable(R.drawable.ic_download).mutate();
        glyph.setTint(Ui.onAccent(Ui.accent(host)));
        download.setCompoundDrawablesRelativeWithIntrinsicBounds(glyph,null,null,null);
        download.setCompoundDrawablePadding(dp(8));
        download.setMinimumWidth(dp(104));
        download.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x30ffffff),
                Ui.shape(Ui.accent(host),24,host),null));
        footer.addView(download,-2,dp(48));
        for (View v : new View[]{searchBox,footer}) {
            var floating = new FrameLayout.LayoutParams(-1,dp(48),Gravity.BOTTOM);
            floating.setMargins(dp(12),0,dp(12),dp(16));
            area.addView(v,floating);
        }
        setContentView(root);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::back);
    }

    private int dp(int n) { return Ui.dp(host,n); }
    private void toast(String text) { Toast.makeText(host,text,Toast.LENGTH_SHORT).show(); }

    @Override public void show() {
        super.show();
        app.watch(accountChange);
        app.watch(transferChange);
        transfers.refresh();
        sync(true);
    }
    @Override public void dismiss() {
        app.unwatch(accountChange);
        app.unwatch(transferChange);
        if (confirmation != null) confirmation.dismiss();
        transfers.close();
        stop();
        menu.close();
        actions.close();
        grid.removeCallbacks(refilter);
        worker.shutdownNow();
        super.dismiss();
    }

    private void transferChanged() {
        if (!isShowing()) return;
        if (transfers.refresh()) {
            if (selecting) reconcileSelection();
            if (filterMode != 0) {
                grid.removeCallbacks(refilter);
                grid.postOnAnimation(refilter);
            }
        }
        updateBadges();
    }

    private void filesChanged() {
        if (filterMode == 1 || filterMode == 3) {
            grid.removeCallbacks(refilter);
            grid.postOnAnimation(refilter);
        }
        updateBadges();
    }

    private void reconcileSelection() {
        selected.values().removeIf(transfers::active);
        updateSelection(false);
    }

    // Progress ticks only update attached badges. Never rebuild the grid or reload covers here.
    private void updateBadges() {
        if (!isShowing()) return;
        for (int i=0; i<grid.getChildCount(); i++) {
            if (grid.getChildAt(i) instanceof Tile tile && tile.getTag() instanceof Favorites.Video video)
                tile.updateBadge(video,true);
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && isShowing()) {
            transfers.recheckFiles();
            if (filterMode != 0) grid.postOnAnimation(refilter);
            if (selecting) reconcileSelection();
            updateBadges();
        }
    }

    private void showActions(View cell,Favorites.Video video) {
        hideKeyboard();
        var link = video.link();
        int version = ticket;
        if (transfers.active(link)) {
            var task = transfers.task(link);
            if (task != null && task.userCancelled) return;
            String[] options = task == null ? new String[]{"查看下载任务"} : new String[]{"取消下载","查看下载任务"};
            menu.videoActions(cell,options,i -> {
                if (!isShowing() || version != ticket) return;
                if (task == null || i == 1) { closePage(); return; }
                if (transfers.task(link) == task && !task.userCancelled)
                    host.startService(new Intent(host,DownloadService.class).setAction("cancel").putExtra("task",task.id));
            });
            return;
        }
        String first = transfers.state(link).retry() ? "重新下载" : "下载";
        menu.videoActions(cell,new String[]{first,"选择"},i -> {
            if (!isShowing() || version != ticket || transfers.active(link)) return;
            if (i == 0) enqueue(List.of(link));
            else {
                beginSelection();
                toggle(video);
            }
        });
    }

    private void back() {
        if (selecting) {
            resetSelection();
            drawBars();
            UiMotion.enter(header,4);
        }
        else closePage();
    }

    private void hideKeyboard() {
        host.getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(search.getWindowToken(),0);
        search.clearFocus();
    }

    private void clearSearch() {
        if (search.length() != 0) search.setText("");
        hideKeyboard();
    }

    private void login() {
        loginPending = true;
        stop();
        host.startActivity(LoginActivity.intent(host,platform,false,""));
    }

    private void accountChanged() {
        if (!isShowing() || loginPending || accountRevision == app.sessions.revision(platform)) return;
        stop();
        actions.close();
        folders = List.of();
        index = 0;
        resetSelection();
        items.clear();
        visible.clear();
        clearSearch();
        tiles.notifyDataSetChanged();
        menu.close();
        if (app.sessions.clearing(platform)) {
            spinner.setVisibility(View.GONE);
            message.removeAllViews();
            message.addView(Ui.text(host,"正在退出账号…",15,Ui.muted(host)));
            message.setVisibility(View.VISIBLE);
            drawBars();
            return;
        }
        sync(true);
    }

    void returnFromLogin() {
        if (!isShowing()) return;
        if (!loginPending) { accountChanged(); return; }
        loginPending = false;
        folders = List.of();
        index = 0;
        resetSelection();
        clearSearch();
        sync(true);
    }

    private void stop() {
        ticket++;
        if (job != null) job.cancel(true);
        if (source != null) source.close();
        source = null;
        job = null;
        busy = false;
        more = false;
    }

    private void sync(boolean restoreFolder) {
        stop();
        transfers.recheckFiles();
        if (app.sessions.clearing(platform)) {
            accountRevision = -1;
            accountChanged();
            return;
        }
        accountRevision = app.sessions.revision(platform);
        menu.close();
        actions.close();
        resetSelection();
        failed = hasSnapshot = false;
        busy = true;
        status.setVisibility(View.GONE);
        String wanted = restoreFolder ? app.prefs().getString("favorites_folder_"+platform,"") : folders.get(index).id();
        var store = app.sessions.favorites(platform);
        var previous = store.cached(wanted);
        int request = ticket;
        if (previous != null) display(previous,false,true);
        else {
            items.clear();
            visible.clear();
            tiles.notifyDataSetChanged();
            grid.setSelection(0);
            message.removeAllViews();
            message.setVisibility(View.GONE);
            spinner.setVisibility(View.VISIBLE);
            spinner.setAlpha(1);
            drawBars();
        }
        job = worker.submit(() -> {
            var cached = previous == null ? store.read(wanted) : previous;
            host.runOnUiThread(() -> {
                if (request != ticket || !isShowing()) return;
                if (previous == null && cached != null) display(cached,false,true);
                startSync(request,store,wanted,cached,false);
            });
        });
    }

    private void refresh() {
        if (busy) { toast("正在刷新收藏夹"); return; }
        if (!hasSnapshot || failed && items.isEmpty()) { sync(true); return; }
        status.setVisibility(View.GONE);
        failed = false;
        busy = true;
        transfers.recheckFiles();
        spinner.setAlpha(1);
        spinner.setVisibility(View.VISIBLE);
        String wanted = folders.isEmpty() ? "" : folders.get(index).id();
        var store = app.sessions.favorites(platform);
        startSync(++ticket,store,wanted,store.cached(wanted),true);
    }

    private void startSync(int request,FavoriteStore store,String wanted,FavoriteStore.Snapshot cached,boolean manual) {
        try { source = new FavoriteSource(host,platform); }
        catch (RuntimeException e) { problem(request,e); return; }
        var api = new Favorites(platform,source);
        job = worker.submit(() -> {
            try {
                var result = api.synchronize(wanted,cached,manual,front -> {
                    if (Thread.currentThread().isInterrupted()) return;
                    if (front.pending()) {
                        store.checkpoint(front);
                        try { store.write(front); }
                        catch (java.io.IOException ignored) { /* The in-memory page remains available. */ }
                    }
                    host.runOnUiThread(() -> {
                        if (request != ticket || !isShowing()) return;
                        if (front.pending()) {
                            if (wanted.equals(front.id()) && hasSnapshot && front.videos().size()<items.size()) return;
                            display(front,false,false);
                        } else {
                            var videos = Favorites.mergeFirst(items,front.videos());
                            display(new FavoriteStore.Snapshot(front.folders(),front.index(),videos),false,false);
                        }
                    });
                });
                if (Thread.currentThread().isInterrupted()) return;
                boolean persisted = true;
                try { store.write(result); }
                catch (java.io.IOException e) { persisted = false; }
                boolean saved = persisted;
                host.runOnUiThread(() -> {
                    if (request != ticket || !isShowing()) return;
                    if (source != null) source.close();
                    source = null;
                    busy = more = false;
                    display(result,true,false);
                    if (!saved) toast("已刷新，本次结果未能保存到本地");
                });
            } catch (Exception e) { host.runOnUiThread(() -> problem(request,e)); }
        });
    }

    private void display(FavoriteStore.Snapshot snapshot,boolean complete,boolean cached) {
        boolean first = !hasSnapshot;
        boolean folderChanged = !folders.equals(snapshot.folders()) || index != snapshot.index();
        if (folderChanged) menu.close();
        if (!first && !folders.isEmpty() && !folders.get(index).id().equals(snapshot.id())) resetSelection();
        folders = snapshot.folders();
        index = snapshot.index();
        hasSnapshot = true;
        spinner.setVisibility(View.GONE);
        more = snapshot.pending() && !snapshot.resume().isEmpty();
        if (complete || cached || first) app.prefs().edit().putString("favorites_folder_"+platform,snapshot.id()).apply();
        if (complete) status.setVisibility(View.GONE);
        else if (snapshot.pending()) {
            status.setOnClickListener(null);
            status.setText("已加载 " + snapshot.videos().size() + " 条，" + (more ? "继续加载中…" : "正在核对分组…"));
            status.setVisibility(View.VISIBLE);
        }
        items.clear();
        items.addAll(snapshot.videos());
        filter(first);
        if (first || folderChanged) drawBars();
        if (complete && !first) updateBadges();
        if (fillingSelection) fillSelection();
        if (first && !cached) UiMotion.enter(grid,5);
    }

    private void problem(int request,Exception error) {
        if (ticket != request || !isShowing()) return;
        stop();
        failed = true;
        fillingSelection = false;
        spinner.setVisibility(View.GONE);
        boolean loggedOut = error instanceof Favorites.LoginRequired;
        if (loggedOut) {
            app.sessions.forgetFavorites(platform);
            hasSnapshot = false;
            folders = List.of();
            index = 0;
            items.clear();
            visible.clear();
            resetSelection();
            tiles.notifyDataSetChanged();
        }
        if (!hasSnapshot || loggedOut) {
            resetSelection();
            message.removeAllViews();
            message.setVisibility(View.VISIBLE);
            String name = LoginSessions.name(platform);
            message.addView(Ui.heading(host,loggedOut ? "登录后查看" + name + "收藏" : "暂时无法同步" + name + "收藏",17));
            Ui.gap(message,14);
            if (!loggedOut) message.addView(Ui.action(host,"重新同步",true,() -> sync(true)));
            Ui.gap(message,6);
            message.addView(Ui.action(host,loggedOut ? "登录" + name : "登录 / 验证",loggedOut,this::login));
        } else {
            filter(false);
            status.setText("已保留 " + items.size() + " 条，点此重试");
            status.setVisibility(View.VISIBLE);
            status.setOnClickListener(v -> {
                var saved = app.sessions.favorites(platform).cached(folders.isEmpty() ? "" : folders.get(index).id());
                if (saved != null && saved.pending()) sync(true);
                else refresh();
            });
        }
        drawBars();
    }

    private void filter(boolean reset) {
        String q = search.getText().toString().strip().toLowerCase(Locale.ROOT);
        var next = new ArrayList<Favorites.Video>();
        for (var item : items) if (item.matches(q) && matchesFilter(item.link())) next.add(item);
        boolean changed = !visible.equals(next);
        if (changed) {
            int pos = grid.getFirstVisiblePosition();
            View top = grid.getChildAt(0);
            int y = top == null ? 0 : top.getTop();
            var anchor = top == null ? null : top.getTag();
            visible.clear();
            visible.addAll(next);
            if (selecting) {
                var ids = new java.util.HashSet<String>();
                for (var v : visible) ids.add(v.link().workKey());
                if (selected.keySet().retainAll(ids) && confirmation != null) confirmation.dismiss();
            }
            tiles.notifyDataSetChanged();
            if (!reset && pos > 0 && anchor instanceof Favorites.Video v) {
                for (int i=0;i<visible.size();i++) {
                    if (v.link().equals(visible.get(i).link())) {
                        if (i != pos) grid.setSelectionFromTop(i,y);
                        break;
                    }
                }
            }
        }
        if (reset) grid.setSelection(0);
        if (!failed || hasSnapshot) {
            message.removeAllViews();
            boolean empty = visible.isEmpty() && (hasSnapshot || !busy);
            message.setVisibility(empty ? View.VISIBLE : View.GONE);
            if (empty) {
                String text = more ? "正在查找…" : q.isEmpty() && filterMode == 0
                        ? "这个收藏夹还没有视频" : "没有找到匹配的视频";
                message.addView(Ui.text(host,text,15,Ui.muted(host)));
            }
        }
        updateActions();
    }

    private boolean matchesFilter(ShareLink link) {
        if (filterMode == 0) return true;
        if (transfers.active(link)) return filterMode == 2;
        if (filterMode == 2) return false;
        boolean saved = transfers.state(link).equals(FavoriteDownloads.Badge.SAVED);
        return filterMode == 3 ? saved : !saved;
    }

    private void showOptions(View anchor) {
        hideKeyboard();
        var box = actions.menu();
        actions.option(box,"刷新",this::refresh);
        actions.option(box,filterMode == 0 ? "筛选" : "筛选 · "+FILTERS[filterMode],() -> {
            var options = actions.menu();
            for (int i=0;i<FILTERS.length;i++) {
                int mode = i;
                var row = actions.option(options,FILTERS[i],() -> {
                    filterMode = mode;
                    filter(true);
                    UiMotion.enter(grid,4);
                });
                if (i == filterMode) {
                    row.setSelected(true);
                    var glyph = host.getDrawable(R.drawable.ic_select).mutate();
                    glyph.setTint(Ui.ink(host));
                    row.setCompoundDrawablesRelativeWithIntrinsicBounds(null,null,glyph,null);
                }
            }
            actions.showMenu(anchor,options);
        });
        var pick = actions.option(box,"选择",this::beginSelection);
        pick.setEnabled(!visible.isEmpty());
        pick.setAlpha(pick.isEnabled() ? 1f : .45f);
        actions.showMenu(anchor,box);
    }

    private static final android.view.animation.PathInterpolator EASE =
            new android.view.animation.PathInterpolator(.2f,.8f,.2f,1f);

    /** Selection lives on the attached tiles. Rebinding data must not restart a tap animation. */
    private void updateSelection(boolean stagger) {
        updateActions();
        for (int i=0; i<grid.getChildCount(); i++) {
            if (grid.getChildAt(i) instanceof Tile tile && tile.getTag() instanceof Favorites.Video video)
                tile.selection(video,true,stagger ? Math.min(i,7)*19 : 0);
        }
    }

    private void swapBar(View view,boolean show) {
        view.animate().cancel();
        if (!UiMotion.canAnimate((View)view.getParent())) {
            view.setVisibility(show ? View.VISIBLE : View.GONE);
            view.setTranslationY(0);
            view.setAlpha(1);
            return;
        }
        if (show && view.getVisibility() != View.VISIBLE) {
            view.setTranslationY(dp(16));
            view.setAlpha(0f);
            view.setVisibility(View.VISIBLE);
        }
        view.animate().alpha(show ? 1f : 0f).translationY(show ? 0 : dp(14))
                .setDuration(show ? 245 : 145).setInterpolator(EASE)
                .withEndAction(() -> { if (!show) view.setVisibility(View.GONE); }).start();
    }

    private String selectionTitle() {
        return selecting ? selected.isEmpty() ? "选择视频" : "已选择 " + selected.size() + " 项" : "收藏夹";
    }

    private void drawBars() {
        header.removeAllViews();
        tabs.removeAllViews();
        var back = Ui.iconAction(host,R.drawable.ic_back,"返回",this::back);
        Ui.floatingSurface(back);
        if (selecting) back.setVisibility(View.INVISIBLE);
        header.addView(back);
        var label = Ui.heading(host,selectionTitle(),16);
        label.setGravity(Gravity.CENTER);
        label.setAccessibilityHeading(true);
        header.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        var choose = Ui.iconAction(host,selecting ? R.drawable.ic_close : R.drawable.ic_more,
                selecting ? "取消选择" : "更多操作",this::back);
        Ui.floatingSurface(choose);
        if (!selecting) choose.setOnClickListener(this::showOptions);
        header.addView(choose);
        for (String key : List.of(Favorites.DOUYIN,Favorites.BILI)) {
            boolean active = key.equals(platform);
            var tab = Ui.action(host,LoginSessions.name(key),false,() -> {
                if (key.equals(platform) || selecting) return;
                platform = key;
                app.prefs().edit().putString("favorites_platform",key).apply();
                filterMode = 0;
                folders = List.of();
                index = 0;
                clearSearch();
                sync(true);
                UiMotion.pop(tabs.getChildAt(key.equals(Favorites.BILI) ? 1 : 0));
            });
            tab.setTextSize(15);
            tab.setPadding(dp(16),0,dp(16),0);
            tab.setBackground(Ui.shape(active ? Ui.accent(host) : 0,22,host));
            tab.setTextColor(active ? Ui.onAccent(Ui.accent(host)) : Ui.muted(host));
            tab.setSelected(active);
            tab.setEnabled(!selecting);
            tabs.addView(tab,-2,dp(44));
        }
        if (!folders.isEmpty()) {
            folderTitle.setText(folders.get(index).name());
            folder.setContentDescription("切换收藏夹，" + folderTitle.getText());
            folder.setEnabled(!selecting);
            float target = selecting ? .52f : 1f;
            if (folderTitle.getAlpha() != target || folderTitle.isSelected() != selecting) {
                folderTitle.setSelected(selecting);
                folderTitle.animate().cancel();
                if (UiMotion.canAnimate(tabs))
                    folderTitle.animate().alpha(target).setDuration(210).setInterpolator(EASE).start();
                else folderTitle.setAlpha(target);
            }
            arrow.setVisibility(selecting ? View.INVISIBLE : View.VISIBLE);
            tabs.addView(folder,new LinearLayout.LayoutParams(0,dp(44),1));
        }
        if (actionsVisible != selecting) {
            actionsVisible = selecting;
            searchBox.setImportantForAccessibility(selecting ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            footer.setImportantForAccessibility(selecting ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            swapBar(searchBox,!selecting);
            swapBar(footer,selecting);
            updateSelection(selecting);
        } else updateActions();
    }

    private boolean actionsVisible;

    private void updateActions() {
        if (header.getChildAt(1) instanceof TextView label && !selectionTitle().contentEquals(label.getText())) {
            label.setText(selectionTitle());
            UiMotion.enter(label,3);
        }
        UiMotion.enabled(download,!selected.isEmpty() && !fillingSelection && !checkingSaved,.55f);
        int available = availableCount();
        UiMotion.enabled(selectAll,available > 0 || more,.55f);
        boolean full = fullySelected(available);
        String hint = fillingSelection ? "停止选择" : full ? "取消全选" :
                available > BatchDownloads.LIMIT || more ? "选前 50 项" : "全选";
        selectAll.setContentDescription(hint);
        selectAll.setTooltipText(hint);
        selectAll.showFull(full || fillingSelection);
    }

    /** Draw the four missing edges in the vector's viewport, keeping the check stationary. */
    private final class SelectAllButton extends ImageButton {
        private final android.graphics.Paint edge = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.animation.ValueAnimator motion = android.animation.ValueAnimator.ofFloat(0f,1f);
        private float progress;

        SelectAllButton() {
            super(FavoriteLibrary.this.host);
            setImageResource(R.drawable.ic_select_all);
            setScaleType(ImageView.ScaleType.CENTER);
            setPadding(0,0,0,0);
            Ui.floatingSurface(this);
            UiMotion.press(this);
            edge.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            edge.setStrokeWidth(1.85f);
            setInk(Ui.ink(host));
            motion.setDuration(260);
            motion.setInterpolator(new android.view.animation.PathInterpolator(.35f,0f,.2f,1f));
            motion.addUpdateListener(a -> {
                progress = (float)a.getAnimatedValue();
                invalidate();
            });
            setOnClickListener(v -> toggleAll());
        }

        private void setInk(int color) {
            edge.setColor(color);
            setImageTintList(android.content.res.ColorStateList.valueOf(color));
        }

        void showFull(boolean full) {
            if (isSelected() == full) return;
            setSelected(full);
            setBackground(Ui.shape(full ? Ui.accent(host) : Ui.cardColor(host),24,host));
            setInk(full ? Ui.onAccent(Ui.accent(host)) : Ui.ink(host));
            if (!selecting || !UiMotion.canAnimate(this)) {
                settle();
            } else if (motion.isStarted() || !full) {
                motion.reverse();
            } else {
                motion.start();
            }
        }

        private void settle() {
            motion.cancel();
            progress = isSelected() ? 1f : 0f;
            invalidate();
        }

        @Override protected void onDetachedFromWindow() {
            settle();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            if (progress <= 0f || getDrawable() == null) return;
            int save = canvas.save();
            canvas.concat(getImageMatrix());
            var bounds = getDrawable().getBounds();
            canvas.scale(bounds.width()/24f,bounds.height()/24f);
            // Each 7-unit gap closes from both ends. Overlap the existing round caps slightly.
            float reach = 3.5f * progress;
            for (int i=0;i<4;i++) {
                canvas.drawLine(8.25f,3.25f,8.5f+reach,3.25f,edge);
                canvas.drawLine(15.75f,3.25f,15.5f-reach,3.25f,edge);
                canvas.rotate(90,12,12);
            }
            canvas.restoreToCount(save);
        }
    }

    private void beginSelection() {
        if (selecting || visible.isEmpty()) return;
        hideKeyboard();
        selecting = true;
        drawBars();
        UiMotion.enter(header,5);
    }
    private void resetSelection() {
        if (confirmation != null) confirmation.dismiss();
        selecting = fillingSelection = false;
        selected.clear();
    }

    private int availableCount() {
        int count = 0;
        for (var video : visible) {
            if (!transfers.active(video.link()) && ++count > BatchDownloads.LIMIT) break;
        }
        return count;
    }

    private boolean fullySelected(int available) {
        return selected.size() == BatchDownloads.LIMIT || !selected.isEmpty() && !more && selected.size() == available;
    }

    private void toggle(Favorites.Video video) {
        if (transfers.active(video.link())) return;
        fillingSelection = false;
        String id = video.link().workKey();
        if (selected.remove(id) == null) {
            if (selected.size() >= BatchDownloads.LIMIT) { toast("一次最多下载 50 项"); return; }
            selected.put(id,video.link());
        }
        updateSelection(false);
    }

    private void toggleAll() {
        if (fillingSelection) {
            fillingSelection = false;
            updateActions();
            return;
        }
        boolean clear = fullySelected(availableCount());
        selected.clear();
        if (clear) updateSelection(true);
        else fillSelection();
    }

    private void fillSelection() {
        for (var video : visible) {
            if (transfers.active(video.link())) continue;
            selected.put(video.link().workKey(),video.link());
            if (selected.size() == BatchDownloads.LIMIT) break;
        }
        fillingSelection = more && selected.size() < BatchDownloads.LIMIT;

        updateSelection(true);
    }

    private void submit() {
        if (!selecting || fillingSelection || selected.isEmpty() || checkingSaved || confirmation != null) return;
        int version = ticket;
        var links = List.copyOf(selected.values());
        checkingSaved = true;
        updateActions();
        transfers.checkSaved(links,saved -> {
            checkingSaved = false;
            if (!isShowing()) return;
            updateActions();
            if (version != ticket || !selecting || fillingSelection || !links.equals(List.copyOf(selected.values()))) return;
            if (saved) confirmDownload(links,version);
            else enqueue(links);
        });
    }

    private void confirmDownload(List<ShareLink> links,int version) {
        var dialog = new android.app.Dialog(host,Ui.dark(host) ? R.style.PocketDarkSheet : R.style.SheetTheme);
        confirmation = dialog;
        dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        dialog.getWindow().setDimAmount(.32f);
        var body = Ui.column(host);
        body.setBackground(Ui.shape(Ui.cardColor(host),26,host));
        body.setPadding(dp(20),dp(24),dp(20),dp(18));
        var title = Ui.heading(host,"已保存的视频会重新下载",17);
        title.setGravity(Gravity.CENTER);
        body.addView(title,-1,-2);
        Ui.gap(body,20);
        var actions = Ui.row(host);
        actions.addView(Ui.action(host,"取消",false,dialog::dismiss),new LinearLayout.LayoutParams(0,dp(44),1));
        actions.addView(new View(host),dp(12),1);
        actions.addView(Ui.action(host,"确定",true,() -> {
            if (!dialog.isShowing()) return;
            dialog.dismiss();
            if (isShowing() && selecting && ticket == version && links.equals(List.copyOf(selected.values())))
                enqueue(links);
        }),new LinearLayout.LayoutParams(0,dp(44),1));
        body.addView(actions,-1,-2);
        dialog.setContentView(body);
        dialog.setOnDismissListener(d -> { if (confirmation == dialog) confirmation = null; });
        dialog.show();
        int width = host.getWindowManager().getCurrentWindowMetrics().getBounds().width();
        dialog.getWindow().setLayout(Math.min(dp(340),width-dp(36)),-2);
        UiMotion.enter(body,6);
    }

    private void enqueue(List<ShareLink> links) {
        int count = app.batch.startFavorites(links);
        if (count < 0) { toast("下载队列还可加入 " + (BatchDownloads.LIMIT-app.batch.pending()) + " 项"); return; }
        if (count == 0) { toast("所选视频已在下载任务中"); return; }
        if (selecting) back();
        transferChanged();
    }

    private final class Tiles extends BaseAdapter {
        public int getCount() { return visible.size(); }
        public Favorites.Video getItem(int i) { return visible.get(i); }
        public long getItemId(int i) { return i; }

        public View getView(int i,View recycled,ViewGroup parent) {
            var video = getItem(i);
            int size = Math.max(dp(64),grid.getColumnWidth());
            Tile tile = recycled instanceof Tile t ? t : new Tile();
            tile.bind(video,size);
            return tile;
        }
    }

    /** The mark remains laid out throughout both directions of the transition. */
    private final class ChoiceMark extends View {
        final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Path tick = new android.graphics.Path();
        final int accent = Ui.accent(host);
        float fraction;

        ChoiceMark() {
            super(FavoriteLibrary.this.host);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            canvas.scale(getWidth()/24f,getHeight()/24f);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(0xffeeeeee);
            canvas.drawCircle(12,12,11.5f,paint);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(1);
            paint.setColor(0xffbcbcbc);
            canvas.drawCircle(12,12,11.5f,paint);
            if (fraction <= 0) return;
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(accent);
            canvas.drawCircle(12,12,12f*Math.min(1,fraction*2f),paint);
            float t = Math.max(0,(fraction-.28f)/.72f);
            if (t == 0) return;
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setColor(Ui.onAccent(accent));
            paint.setStrokeWidth(1.7f);
            tick.rewind();
            tick.moveTo(6.8f,12.7f);
            float first = Math.min(1,t*3);
            tick.lineTo(6.8f+4*first,12.7f+4.1f*first);
            if (t > 1f/3) {
                float second = (3*t-1)/2;
                tick.lineTo(10.8f+6.7f*second,16.8f-9.6f*second);
            }
            canvas.drawPath(tick,paint);
        }
    }

    /** A stationary tray and a moving arrow become a checked tray after the file is saved. */
    private final class DownloadSymbol extends android.graphics.drawable.Drawable {
        private final android.graphics.Paint pen = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path tray = new android.graphics.Path();
        private final android.graphics.Path head = new android.graphics.Path();
        private final android.graphics.Path tick = new android.graphics.Path();
        private boolean done;

        DownloadSymbol() {
            int side = dp(16);
            setBounds(0,0,side,side);
            pen.setColor(android.graphics.Color.WHITE);
            pen.setStyle(android.graphics.Paint.Style.STROKE);
            pen.setStrokeWidth(2.2f);
            pen.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            pen.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            tray.moveTo(3.5f,16.5f);
            tray.lineTo(3.5f,18.5f);
            tray.quadTo(3.5f,21,6,21);
            tray.lineTo(18,21);
            tray.quadTo(20.5f,21,20.5f,18.5f);
            tray.lineTo(20.5f,16.5f);
            head.moveTo(7.5f,9);
            head.lineTo(12,13.5f);
            head.lineTo(16.5f,9);
            tick.moveTo(5.8f,9.5f);
            tick.lineTo(10.1f,13.8f);
            tick.lineTo(18.4f,4.8f);
        }

        @Override public void draw(android.graphics.Canvas canvas) {
            int save = canvas.save();
            var b = getBounds();
            canvas.translate(b.left,b.top);
            canvas.scale(b.width()/24f,b.height()/24f);
            canvas.drawPath(tray,pen);
            if (done) {
                canvas.drawPath(tick,pen);
            } else if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                // Crossfade two arrows one pitch apart to keep the motion downward across the loop.
                float phase = (android.os.SystemClock.uptimeMillis() % 950L) / 950f;
                float incoming = Math.min(1f, phase * 2f);
                int alpha = pen.getAlpha();
                canvas.clipRect(0,0,24,19);
                drawArrow(canvas,12f * phase - 9f,Math.round(alpha * incoming));
                if (incoming < 1f)
                    drawArrow(canvas,12f * phase + 3f,Math.round(alpha * (1f - incoming)));
                pen.setAlpha(alpha);
                if (getCallback() instanceof View v && v.isShown() && v.getWindowVisibility()==View.VISIBLE)
                    v.postInvalidateOnAnimation();
            } else {
                drawArrow(canvas,0,pen.getAlpha());
            }
            canvas.restoreToCount(save);
        }

        private void drawArrow(android.graphics.Canvas canvas, float offset, int alpha) {
            int save = canvas.save();
            canvas.translate(0,offset);
            pen.setAlpha(alpha);
            canvas.drawLine(12,2.7f,12,13.5f,pen);
            canvas.drawPath(head,pen);
            canvas.restoreToCount(save);
        }

        @Override public void setAlpha(int alpha) { pen.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { pen.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private final class Tile extends FrameLayout {
        final DownloadSymbol symbol = new DownloadSymbol();
        FavoriteDownloads.Badge lastBadge;
        final ImageView cover;
        final ChoiceMark mark;
        final android.graphics.drawable.GradientDrawable border;
        final android.animation.ValueAnimator reveal = new android.animation.ValueAnimator();
        final android.animation.ValueAnimator check = new android.animation.ValueAnimator();
        boolean showingMark, checked;
        FavoriteStore boundStore;
        float exposure;
        final TextView title, badge;
        Tile() {
            super(FavoriteLibrary.this.host);
            border = Ui.shape(0,24,host);
            border.setStroke(dp(2),Ui.accent(host));
            border.setAlpha(0);
            setForeground(border);
            reveal.setInterpolator(EASE);
            reveal.addUpdateListener(a -> showMark((float)a.getAnimatedValue()));
            check.setInterpolator(new android.view.animation.PathInterpolator(.3f,0f,.22f,1f));
            check.addUpdateListener(a -> showCheck((float)a.getAnimatedValue()));
            setBackground(Ui.shape(Ui.soft(host),24,host));
            setClipToOutline(true);
            var placeholder = new ImageView(host);
            placeholder.setImageResource(R.drawable.ic_broken_video);
            placeholder.setColorFilter(Ui.muted(host));
            addView(placeholder,new FrameLayout.LayoutParams(dp(36),dp(36),Gravity.CENTER));
            cover = new ImageView(host);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(cover,-1,-1);
            var gradient = new View(host);
            gradient.setBackground(new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x00000000,0x99000000}));
            addView(gradient,new FrameLayout.LayoutParams(-1,dp(62),Gravity.BOTTOM));
            var play = new ImageView(host);
            play.setImageResource(R.drawable.ic_play_file);
            play.setBackground(Ui.shape(0x44000000,16,host));
            var p = new FrameLayout.LayoutParams(dp(28),dp(28),Gravity.BOTTOM|Gravity.START);
            p.bottomMargin = p.leftMargin = dp(10);
            addView(play,p);
            title = Ui.text(host,"",13,0xffffffff);
            title.setSingleLine();
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            title.setGravity(Gravity.CENTER_VERTICAL);
            var t = new FrameLayout.LayoutParams(-1,dp(28),Gravity.BOTTOM);
            t.setMargins(dp(44),0,dp(12),dp(10));
            addView(title,t);
            badge = Ui.text(host,"",12,0xffffffff);
            badge.setGravity(Gravity.CENTER);
            badge.setSingleLine(true);
            badge.setIncludeFontPadding(false);
            badge.setFontFeatureSettings("tnum");
            badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            badge.setPadding(dp(8),0,dp(8),0);
            badge.setAutoSizeTextTypeUniformWithConfiguration(9,12,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            badge.setBackground(Ui.shape(0xb50d0d0d,16,host));
            badge.setVisibility(View.GONE);
            var label = new FrameLayout.LayoutParams(-2,dp(26),Gravity.TOP|Gravity.START);
            label.setMarginStart(dp(10));
            label.topMargin = dp(12);
            addView(badge,label);
            mark = new ChoiceMark();
            var m = new FrameLayout.LayoutParams(dp(24),dp(24),Gravity.TOP|Gravity.END);
            m.setMargins(0,dp(14),dp(14),0);
            addView(mark,m);
        }
        void bind(Favorites.Video video,int side) {
            if (getLayoutParams() == null || getLayoutParams().height != side)
                setLayoutParams(new AbsListView.LayoutParams(-1,side));
            var store = app.sessions.favorites(platform);
            boolean same = store == boundStore && video.equals(getTag());
            boolean sameWork = store == boundStore && getTag() instanceof Favorites.Video old && old.link().equals(video.link());
            boundStore = store;
            if (!same) {
                setTag(video);
                title.setText(video.title());
                PreviewImages.favorite(cover,video,store,sameWork);
            }
            selection(video,same && isAttachedToWindow(),0);
        }

        private void showMark(float value) {
            exposure = value;
            mark.setAlpha(value);
            mark.setTranslationY(-dp(6)*(1-value));
            float scale = .48f + .52f*value;
            mark.setScaleX(scale);
            mark.setScaleY(scale);
        }

        private void showCheck(float value) {
            mark.fraction = value;
            mark.invalidate();
            border.setAlpha(Math.round(value*255));
            float scale = 1f - .036f*value;
            setScaleX(scale);
            setScaleY(scale);
        }

        void selection(Favorites.Video video,boolean animate,int delay) {
            boolean selectable = selecting && !transfers.active(video.link());
            boolean chosen = selectable && selected.containsKey(video.link().workKey());
            if (animate && showingMark == selectable && checked == chosen
                    && badge.getMaxWidth() == Math.max(dp(54),getLayoutParams().height-dp(selectable ? 54 : 20))) return;
            boolean run = animate && UiMotion.canAnimate(this);
            if (!run || showingMark != selectable) {
                reveal.cancel();
                showingMark = selectable;
                float target = selectable ? 1f : 0f;
                if (run) {
                    reveal.setFloatValues(exposure,target);
                    reveal.setStartDelay(selectable ? delay : 0);
                    reveal.setDuration(selectable ? 240 : 170);
                    reveal.start();
                } else showMark(target);
            }
            if (!run || checked != chosen) {
                check.cancel();
                checked = chosen;
                float target = chosen ? 1f : 0f;
                if (run) {
                    check.setFloatValues(mark.fraction,target);
                    check.setStartDelay(delay);
                    check.setDuration(chosen ? 250 : 190);
                    check.start();
                } else showCheck(target);
            }
            int max = Math.max(dp(54),getLayoutParams().height-dp(selectable ? 54 : 20));
            if (badge.getMaxWidth() != max) badge.setMaxWidth(max);
            updateBadge(video,false);
        }

        @Override protected void onDetachedFromWindow() {
            reveal.cancel();
            check.cancel();
            super.onDetachedFromWindow();
        }

        void updateBadge(Favorites.Video video,boolean progressOnly) {
            var state = transfers.state(video.link());
            if (progressOnly && state.equals(lastBadge)) return;
            boolean done = state.equals(FavoriteDownloads.Badge.SAVED);
            boolean moving = state.downloading();
            boolean hasIcon = moving || done;
            boolean hasText = !done && !state.text().isEmpty();
            boolean visible = hasIcon || hasText;
            boolean entered = badge.getVisibility() != View.VISIBLE;
            boolean completed = done && !state.equals(lastBadge);
            if (!progressOnly) badge.clearAnimation();
            if (lastBadge == null || lastBadge.downloading() != moving
                    || lastBadge.equals(FavoriteDownloads.Badge.SAVED) != done) {
                symbol.done = done;
                badge.setCompoundDrawablesRelative(hasIcon ? symbol : null,null,null,null);
                badge.invalidate();
            }
            lastBadge = state;
            int gap = moving && hasText ? dp(3) : 0;
            if (badge.getCompoundDrawablePadding() != gap) badge.setCompoundDrawablePadding(gap);
            int pad = dp(!hasText || showingMark ? 5 : 8);
            if (badge.getPaddingLeft() != pad) badge.setPadding(pad,0,pad,0);
            String display = hasText ? state.text() : "";
            if (!display.contentEquals(badge.getText())) badge.setText(display);
            badge.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (progressOnly && visible && (entered || completed)) UiMotion.enter(badge,3);
            String spoken = moving ? "下载中" + display : state.text();
            setContentDescription(video.title() + "，" + video.author()
                    + (spoken.isEmpty() ? "" : "，" + spoken) + (checked ? "，已选择" : ""));
        }
    }

    /** Intercept only a deliberate downward drag at the very top, including empty states. */
    private final class PullArea extends FrameLayout {
        private float x,y;
        private boolean eligible,drag;
        private final int slop = android.view.ViewConfiguration.get(host).getScaledTouchSlop();
        PullArea() { super(FavoriteLibrary.this.host); }
        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                eligible = !grid.canScrollVertically(-1) && !busy && !selecting;
                drag = false;
                x = e.getX(); y = e.getY();
            }
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE && eligible && !busy && !selecting) {
                float dy = e.getY()-y;
                if (dy < -slop || Math.abs(e.getX()-x)>slop && Math.abs(e.getX()-x)>dy) eligible = false;
                else if (dy > slop && !grid.canScrollVertically(-1)) drag = true;
            }
            return drag;
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) return eligible;
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE && eligible && !busy && !selecting) {
                float delta = Math.min(dp(88),Math.max(0,(e.getY()-y-slop)*.48f));
                drag = delta > 0;
                grid.animate().cancel();
                grid.setTranslationY(delta);
                spinner.setVisibility(View.VISIBLE);
                spinner.setAlpha(Math.min(1,delta/dp(48)));
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                boolean refresh = drag && grid.getTranslationY() >= dp(48)
                        && e.getActionMasked() == MotionEvent.ACTION_UP && !busy && !selecting;
                eligible = drag = false;
                grid.animate().translationY(0).setDuration(190).start();
                if (refresh) refresh();
                else if (!busy) spinner.setVisibility(View.GONE);
            }
            return true;
        }
    }
}
