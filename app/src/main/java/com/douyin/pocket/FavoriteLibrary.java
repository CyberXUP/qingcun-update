package com.douyin.pocket;

import com.cyberxup.qingcun.ui.DownloadSymbol;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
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
    private final TextView folderTitle, statusText;
    private final LinearLayout status;
    private final ProgressBar loadingIcon;
    private final View arrow;
    private final EditText search;
    private final Button download;
    private final LibrarySelection.SelectAllButton selectAll;
    private final FavoriteDownloads transfers;
    private android.app.Dialog confirmation;
    private boolean checkingSaved;
    private final Runnable transferChange = this::transferChanged;
    private final FavoritePull pull;
    private final LibraryEmptyState empty;
    private boolean manualQueued, fromCache, manualRefresh;
    private final LibraryGrid grid;
    private final Tiles tiles = new Tiles();
    private final FavoriteCovers.Viewport viewport = new FavoriteCovers.Viewport();
    private final Runnable loadNearby = this::loadNearby;
    private final Reflow reflow = new Reflow();
    private final List<Favorites.Video> items = new ArrayList<>(), visible = new ArrayList<>();
    private final LinkedHashMap<String,ShareLink> selected = new LinkedHashMap<>();
    private List<Favorites.Folder> folders = List.of();
    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor();
    private Future<?> job;
    private FavoriteSource source;
    private Runnable stopListening;
    private final LibraryMenu actions;
    private record Filter(String label,int icon) {}
    private static final Filter[] FILTERS = {
            new Filter("全部视频",R.drawable.ic_video), new Filter("未下载",R.drawable.ic_download),
            new Filter("下载中",R.drawable.ic_pending_download), new Filter("已下载",R.drawable.ic_select)
    };
    private int filterMode;
    private boolean mosaic;
    private static final String GRID_PREF = "favorites_grid";
    private boolean hasSnapshot, partialSnapshot;
    private final Runnable refilter = () -> { if (isShowing() && filterMode != 0) filter(false); };
    private String platform;
    private int ticket, index, accountRevision;
    private final Runnable accountChange = this::accountChanged;
    private boolean busy, more, selecting, loginPending, failed, fillingSelection;


    static String lastPlatform(PocketApp app) {
        String last = app.prefs().getString("favorites_platform","");
        if (Favorites.PLATFORMS.contains(last)) return last;
        return Favorites.PLATFORMS.stream().filter(p -> app.sessions.state(p).loggedIn())
                .findFirst().orElse(Favorites.DOUYIN);
    }

    FavoriteLibrary(Activity activity, PocketApp app) {
        super(activity);
        host = activity;
        this.app = app;
        transfers = new FavoriteDownloads(app,this::filesChanged);
        platform = lastPlatform(app);
        var root = Ui.column(host);
        menu = new SettingsUi(host,root);
        root.setBackgroundColor(menu.background());
        root.setFocusableInTouchMode(true);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        // Keep the bottom gap on the floating controls so rows can draw to the system inset.
        Ui.insets(host,root,0,1280);
        header = Ui.row(host);
        actions = new LibraryMenu(host,this,header);
        header.setClipChildren(false);
        root.addView(header,-1,dp(48));
        tabs = Ui.row(host);
        var area = new FrameLayout(host);
        var controls = new LibraryControls(root,tabs,area,76);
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
        status = Ui.row(host);
        status.setGravity(Gravity.CENTER);
        status.setBaselineAligned(false);
        loadingIcon = new ProgressBar(host,null,android.R.attr.progressBarStyleSmall);
        loadingIcon.setIndeterminate(true);
        loadingIcon.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.muted(host)));
        loadingIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var iconSize = new LinearLayout.LayoutParams(dp(15),dp(15));
        iconSize.setMarginEnd(dp(6));
        status.addView(loadingIcon,iconSize);
        statusText = Ui.text(host,"",13,Ui.muted(host));
        status.addView(statusText,-2,-2);
        status.setPadding(0,0,0,dp(10));
        status.setVisibility(View.GONE);
        root.addView(status,-1,-2);

        root.addView(area,new LinearLayout.LayoutParams(-1,0,1));
        grid = new LibraryGrid(host,new FavoriteSelection());
        mosaic = app.prefs().getBoolean(GRID_PREF,true);
        grid.mosaic(mosaic);
        grid.setHorizontalSpacing(dp(16));
        grid.setVerticalSpacing(dp(16));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        grid.setVerticalScrollBarEnabled(false);
        grid.setSelector(android.R.color.transparent);
        grid.setPadding(0,0,0,dp(Ui.wide(host) ? 16 : 104));
        grid.setClipToPadding(false);
        grid.setAdapter(tiles);
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view,int state) {}
            @Override public void onScroll(AbsListView view,int first,int count,int total) {
                if (first==lastFirst && count==lastCount && grid.getNumColumns()==lastColumns) return;
                lastFirst = first;
                lastCount = count;
                lastColumns = grid.getNumColumns();
                scheduleNearby();
            }
            int lastFirst = -1, lastCount = -1, lastColumns = -1;
        });
        grid.setOnItemClickListener((parent,cell,i,id) -> {
            if (i < 0 || i >= visible.size()) return;
            var video = visible.get(i);
            if (transfers.active(video.link())) {
                if (selecting) return;
                var task = transfers.task(video.link());
                if (task != null && !task.writing && !task.userCancelled) app.togglePause(task);
                return;
            }
            if (selecting) toggle(video);
            else {
                try { host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(video.link().url()))); }
                catch (android.content.ActivityNotFoundException e) { toast("没有可打开"+itemName()+"的应用"); }
            }
        });
        empty = new LibraryEmptyState(host);
        message = Ui.column(host);
        message.setGravity(Gravity.CENTER);
        pull = new FavoritePull(grid,message,
                () -> !selecting && !loginPending && !app.sessions.clearing(platform),this::refresh);
        area.addView(pull,-1,-1);
        searchBox = Ui.row(host);
        searchBox.setVisibility(View.GONE);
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
        selectAll = new LibrarySelection.SelectAllButton(host,this::toggleAll);
        footer.addView(selectAll,dp(48),dp(48));
        footer.addView(new View(host),new LinearLayout.LayoutParams(0,1,1));
        download = Ui.action(host,"下载",true,this::submit);
        download.setTextSize(15);
        var glyph = host.getDrawable(R.drawable.ic_download).mutate();
        glyph.setTint(Ui.onAccent(Ui.accent(host)));
        download.setCompoundDrawablesRelativeWithIntrinsicBounds(glyph,null,null,null);
        download.setCompoundDrawablePadding(dp(8));
        download.setMinimumWidth(dp(104));
        com.cyberxup.qingcun.ui.FloatingSurface.apply(download,Ui.accent(host),Ui.dark(host),true);
        footer.addView(download,-2,dp(48));
        controls.add(searchBox,12);
        controls.add(footer,12);
        setContentView(root);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::back);
    }

    private int dp(int n) { return Ui.dp(host,n); }
    private void toast(String text) { Toast.makeText(host,text,Toast.LENGTH_SHORT).show(); }

    record State(String platform, int revision, int filter, String query, boolean selecting,
                 List<String> selected, int first) {}
    private State restoring;

    State state() {
        if (restoring != null) return restoring;
        return new State(platform,accountRevision,filterMode,search.getText().toString(),selecting,
                List.copyOf(selected.keySet()),grid.getFirstVisiblePosition());
    }

    void restore(State state) {
        if (!platform.equals(state.platform()) || app.sessions.revision(platform)!=state.revision()) return;
        restoring = state;
        filterMode = state.filter();
        search.setText(state.query());
    }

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

    private void showActions(View cell,Favorites.Video video) {
        hideKeyboard();
        var link = video.link();
        int version = ticket;
        var box = actions.menu();
        if (transfers.active(link)) {
            var task = transfers.task(link);
            if (task != null && task.userCancelled) return;
            if (task != null) actions.option(box,R.drawable.ic_close,"取消下载",() -> {
                if (isShowing() && version == ticket && transfers.task(link) == task && !task.userCancelled)
                    host.startService(new Intent(host,DownloadService.class).setAction("cancel").putExtra("task",task.id));
            });
            actions.option(box,R.drawable.ic_rows,"查看下载任务",() -> {
                if (isShowing() && version == ticket) closePage();
            });
        } else {
            boolean retry = transfers.state(link).retry();
            actions.option(box,retry ? R.drawable.ic_refresh : R.drawable.ic_download,
                    retry ? "重新下载" : "下载",() -> {
                if (!isShowing() || version != ticket || transfers.active(link)) return;
                enqueue(List.of(link));
            });
            actions.option(box,R.drawable.ic_select,"选择",() -> {
                if (!isShowing() || version != ticket || transfers.active(link)) return;
                beginSelection();
                toggle(video);
            });
        }
        actions.showMenu(cell,box);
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
            hasSnapshot = false;
            status.setVisibility(View.GONE);
            message.removeAllViews();
            var signingOut = Ui.text(host,"正在退出账号…",15,Ui.muted(host));
            signingOut.setGravity(Gravity.CENTER);
            message.addView(signingOut);
            message.setVisibility(View.VISIBLE);
            drawBars();
            return;
        }
        sync(true);
    }

    void onHostResume() {
        if (!isShowing()) return;
        if (!loginPending) {
            // Activity resume covers external players and file managers. Local popup
            // focus changes must not invalidate the download badges or filter.
            accountChanged();
            if (!app.sessions.clearing(platform)) {
                transfers.recheckFiles();
                if (filterMode != 0) grid.postOnAnimation(refilter);
                if (selecting) reconcileSelection();
                updateBadges();
            }
            return;
        }
        loginPending = false;
        folders = List.of();
        index = 0;
        resetSelection();
        clearSearch();
        sync(true);
    }

    private void scheduleNearby() {
        viewport.cancel();
        grid.removeCallbacks(loadNearby);
        if (!visible.isEmpty()) grid.postDelayed(loadNearby,85);
    }

    private void loadNearby() {
        if (!isShowing() || !grid.isShown() || loginPending || app.sessions.clearing(platform)) return;
        int first = grid.getFirstVisiblePosition();
        viewport.update(app.sessions.favorites(platform),visible,first,
                grid.getLastVisiblePosition()-first+1,grid.getNumColumns());
    }

    private void stop() {
        grid.removeCallbacks(loadNearby);
        viewport.cancel();
        pull.reset();
        reflow.clear();
        grid.endStroke();
        cancelSync();
    }

    private void cancelSync() {
        manualQueued = false;
        ticket++;
        if (stopListening != null) stopListening.run();
        stopListening = null;
        if (job != null) job.cancel(true);
        if (source != null) source.close();
        source = null;
        job = null;
        busy = false;
        more = false;
    }

    private void sync(boolean restoreFolder) {
        if (restoring != null && (!platform.equals(restoring.platform())
                || app.sessions.revision(platform)!=restoring.revision())) restoring = null;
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
        fromCache = manualRefresh = false;
        failed = hasSnapshot = false;
        busy = true;
        status.setVisibility(View.GONE);
        String wanted = restoreFolder ? app.prefs().getString("favorites_folder_"+platform,"") : folders.get(index).id();
        var store = app.sessions.favorites(platform);
        var previous = store.cached(wanted);
        int firstScreen = Math.min(36,Math.max(12,host.getResources().getConfiguration().screenWidthDp/160*5));
        int request = ticket;
        if (previous != null) display(previous,false,true);
        else {
            items.clear();
            visible.clear();
            tiles.notifyDataSetChanged();
            grid.setSelection(0);
            message.removeAllViews();
            message.setVisibility(View.GONE);
            // A disk hit must open at the same position as a memory hit.
            drawBars();
        }
        job = worker.submit(() -> {
            var cached = previous == null ? store.read(wanted) : previous;
            if (cached != null && previous == null) FavoriteCovers.warm(store,cached.videos(),firstScreen);
            host.runOnUiThread(() -> {
                if (request != ticket || !isShowing()) return;
                if (cached == null) pull.start();
                else if (previous == null) display(cached,false,true);
                startSync(request,store,wanted,cached,false);
            });
        });
    }

    private void refresh() {
        if (busy) {
            // A background probe may only check two pages. Coalesce manual requests
            // into one full check, never run two sources for the same folder at once.
            if (!pull.refreshing()) {
                // XHS already walks the whole collection. Join that run on pull-to-refresh.
                manualQueued = !isXhs() && hasSnapshot && !more;
                manualRefresh = true;
                pull.start();
            }
            return;
        }
        if (!hasSnapshot) { sync(true); return; }
        status.setVisibility(View.GONE);
        manualRefresh = true;
        failed = false;
        busy = true;
        if (partialSnapshot && visible.isEmpty()) empty.loading("正在查找…");
        transfers.recheckFiles();
        pull.start();
        String wanted = folders.isEmpty() ? "" : folders.get(index).id();
        var store = app.sessions.favorites(platform);
        startSync(++ticket,store,wanted,store.cached(wanted),true);
    }

    private void startSync(int request,FavoriteStore store,String wanted,FavoriteStore.Snapshot cached,boolean manual) {
        var importing = app.sessions.importing(platform);
        if (importing != null && !manual) {
            stopListening = importing.listen(wanted,page -> {
                if (request!=ticket || !isShowing() || !store.active() || !busy) return;
                if (page == null) {
                    // A missing or failed folder can still use the normal foreground reader.
                    stopListening = null;
                    startSync(request,store,wanted,store.cached(wanted),false);
                    return;
                }
                if (!page.id().equals(wanted) && !(wanted.isEmpty() && page.index()==0)) return;
                if (!page.pending()) {
                    if (stopListening != null) stopListening.run();
                    stopListening = null;
                    manualQueued = busy = more = false;
                }
                if (!page.pending() || !hasSnapshot || page.videos().size()>=items.size())
                    display(page,!page.pending(),false);
            });
            return;
        }
        try { source = new FavoriteSource(host,platform); }
        catch (RuntimeException e) { problem(request,e); return; }
        var api = source;
        boolean backgroundXhs = isXhs() && cached != null;
        job = worker.submit(() -> {
            try {
                var result = api.synchronize(store,wanted,manual,front -> {
                    if (Thread.currentThread().isInterrupted()) return;
                    // A partial scan must never replace or reorder an already displayed XHS
                    // collection. Checkpoint a growing first import for interrupted starts.
                    if (backgroundXhs && !cached.pending()) return;
                    if (front.pending()) {
                        store.checkpoint(front);
                        try { store.write(front); }
                        catch (java.io.IOException ignored) { /* The in-memory page remains available. */ }
                    }
                    if (backgroundXhs) return;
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
                boolean saved = api.persisted;
                host.runOnUiThread(() -> {
                    if (request != ticket || !isShowing()) return;
                    if (source != null) source.close();
                    source = null;
                    busy = more = false;
                    display(result,true,false);
                    if (manualQueued) {
                        manualQueued = false;
                        refresh();
                    }
                    if (!saved && (!fromCache || manualRefresh)) toast("已刷新，本次结果未能保存到本地");
                });
            } catch (Exception e) { host.runOnUiThread(() -> problem(request,e)); }
        });
    }

    private void display(FavoriteStore.Snapshot snapshot,boolean complete,boolean cached) {
        boolean first = !hasSnapshot;
        boolean folderChanged = !folders.equals(snapshot.folders()) || index != snapshot.index();
        if (folderChanged) {
            menu.close();
            actions.close();
        }
        boolean switched = !first && !folders.isEmpty() && !folders.get(index).id().equals(snapshot.id());
        if (switched) resetSelection();
        folders = snapshot.folders();
        index = snapshot.index();
        hasSnapshot = true;
        if (!manualQueued && (first || complete)) pull.finish();
        if (cached) fromCache = true;
        partialSnapshot = !fromCache && !complete;
        more = partialSnapshot && snapshot.pending() && !snapshot.resume().isEmpty();
        if (complete || cached || first) app.prefs().edit().putString("favorites_folder_"+platform,snapshot.id()).apply();
        if (complete || fromCache) status.setVisibility(View.GONE);
        else if (snapshot.pending()) {
            status.setOnClickListener(null);
            status.setClickable(false);
            loadingIcon.setVisibility(View.VISIBLE);
            int count = isXhs() ? snapshot.ordered() : snapshot.videos().size();
            statusText.setText("已加载 " + count + " 条，" + (more ? "继续加载中…" : "正在核对分组…"));
            status.setVisibility(View.VISIBLE);
        }
        items.clear();
        items.addAll(snapshot.videos());
        filter(first || switched);
        if (first && restoring != null) {
            if (restoring.selecting() && !visible.isEmpty()) {
                selecting = true;
                var available = new java.util.HashMap<String,ShareLink>();
                for (var video : visible) available.put(video.link().workKey(),video.link());
                for (String id : restoring.selected()) {
                    var link = available.get(id);
                    if (link != null && !transfers.active(link)) selected.put(id,link);
                }
            }
            if (!visible.isEmpty()) grid.setSelection(Math.min(restoring.first(),visible.size()-1));
            restoring = null;
        }
        if (first || folderChanged) drawBars();
        if (complete && !first) updateBadges();
        if (fillingSelection) fillSelection();
        if (first && !cached) UiMotion.enter(grid,5);
    }

    private void problem(int request,Exception error) {
        if (ticket != request || !isShowing()) return;
        boolean retryManual = manualQueued && hasSnapshot && !(error instanceof Favorites.LoginRequired);
        cancelSync();
        if (retryManual) { refresh(); return; }
        pull.finish();
        failed = true;
        fillingSelection = false;
        boolean loggedOut = error instanceof Favorites.LoginRequired;
        if (loggedOut) {
            actions.close();
            menu.close();
            grid.endStroke();
            reflow.clear();
            app.sessions.forgetFavorites(platform);
            hasSnapshot = false;
            folders = List.of();
            index = 0;
            items.clear();
            visible.clear();
            resetSelection();
            tiles.notifyDataSetChanged();
        }
        if (hasSnapshot && (fromCache || isXhs())) {
            // Keep the search, selection and grid anchored on a transient background error.
            // Explicit sign-out and expired logins have already cleared the account above.
            status.setVisibility(View.GONE);
            partialSnapshot = failed = false;
            filter(false);
            if (manualRefresh) toast("刷新未完成，已保留本地收藏");
            return;
        }
        if (!hasSnapshot || items.isEmpty()) {
            restoring = null;
            hasSnapshot = false;
            resetSelection();
            clearSearch();
            status.setVisibility(View.GONE);
            showAccessPrompt(loggedOut);
        } else {
            filter(false);
            loadingIcon.setVisibility(View.GONE);
            statusText.setText("已保留 " + items.size() + " 条，点此重试");
            status.setVisibility(View.VISIBLE);
            status.setOnClickListener(v -> {
                var saved = app.sessions.favorites(platform).cached(folders.isEmpty() ? "" : folders.get(index).id());
                if (saved != null && saved.pending()) sync(true);
                else refresh();
            });
        }
        drawBars();
    }

    private void showAccessPrompt(boolean loggedOut) {
        String name = LoginSessions.name(platform);
        var prompt = new LibraryEmptyState(host);
        int pad = dp(Ui.shortWindow(host) ? 4 : 16);
        prompt.setPadding(dp(16),pad,dp(16),Ui.wide(host) ? pad : dp(100));
        prompt.show(loggedOut ? Ui.platformIcon(platform) : R.drawable.ic_refresh,
                loggedOut ? "登录后查看" + name + "收藏" : "暂时无法同步" + name + "收藏",
                loggedOut ? (Favorites.BILI.equals(platform) ? "同步收藏夹，批量下载喜欢的视频。" : "同步收藏夹，批量下载图文和视频。")
                        : "请检查网络连接，或重新登录账号。");
        var action = Ui.pill(host,loggedOut ? "登录" + name : "重新同步",Ui.Tone.PRIMARY,44,
                loggedOut ? this::login : () -> sync(true));
        action.setPaddingRelative(dp(24),dp(6),dp(24),dp(6));
        var params = new LinearLayout.LayoutParams(-2,-2);
        params.topMargin = dp(20);
        prompt.addView(action,params);
        if (!loggedOut) {
            var login = Ui.pill(host,"登录 / 验证",Ui.Tone.NEUTRAL,44,this::login);
            login.setPaddingRelative(dp(24),dp(6),dp(24),dp(6));
            var secondary = new LinearLayout.LayoutParams(-2,-2);
            secondary.topMargin = dp(10);
            prompt.addView(login,secondary);
        }
        var scroll = new ScrollView(host);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(prompt,-1,-2);
        message.removeAllViews();
        message.addView(scroll,-1,-1);
        message.setVisibility(View.VISIBLE);
        UiMotion.enter(prompt,6);
    }

    private void filter(boolean reset) {
        if (!reset && grid.deferWhileHeld(() -> filter(false))) return;
        if (reset) reflow.clear();
        String q = search.getText().toString().strip().toLowerCase(Locale.ROOT);
        var next = new ArrayList<Favorites.Video>();
        for (var item : items) if (item.matches(q) && matchesFilter(item.link())) next.add(item);
        boolean changed = !visible.equals(next);
        if (changed) {
            grid.endStroke();
            if (!reset) reflow.capture(next);
            int pos = grid.getFirstVisiblePosition();
            View top = grid.getChildAt(0);
            int y = top == null ? 0 : top.getTop();
            var anchor = top == null ? null : top.getTag();
            visible.clear();
            visible.addAll(next);
            if (selecting) {
                var ids = new java.util.HashSet<String>();
                for (var v : visible) {
                    ids.add(v.link().workKey());
                    // A disk snapshot has canonical URLs. Use fresh page links when available.
                    if (isXhs()) selected.replace(v.link().workKey(),v.link());
                }
                if (selected.keySet().retainAll(ids) && confirmation != null) confirmation.dismiss();
            }
            tiles.notifyDataSetChanged();
            if (!reset && pos > 0 && anchor instanceof Favorites.Video v) {
                for (int i=0;i<visible.size();i++) {
                    if (v.link().workKey().equals(visible.get(i).link().workKey())) {
                        if (i != pos) grid.setSelectionFromTop(i,y);
                        break;
                    }
                }
            }
        }
        if (reset) grid.setSelection(0);
        if (reset || changed) scheduleNearby();
        if (hasSnapshot) {
            boolean showEmpty = visible.isEmpty();
            boolean entering = showEmpty && (message.getVisibility() != View.VISIBLE || empty.getParent() == null);
            if (showEmpty) {
                if (empty.getParent() == null) {
                    message.removeAllViews();
                    message.addView(empty,-1,-1);
                }
                if (partialSnapshot && busy) empty.loading("正在查找…");
                else if (partialSnapshot && failed) empty.show(R.drawable.ic_refresh,"同步尚未完成","下拉重试，查看完整的收藏。");
                else if (!q.isEmpty() || filterMode != 0) empty.noMatches(!q.isEmpty(),itemName());
                else empty.show(R.drawable.ic_bookmark,"这个收藏夹还是空的",
                        folders.isEmpty() || folders.get(index).id().isEmpty()
                                ? "在"+LoginSessions.name(platform)+"收藏的"+itemName()+"会显示在这里。"
                                : "添加到这个收藏夹的"+itemName()+"会显示在这里。");
            }
            message.setVisibility(showEmpty ? View.VISIBLE : View.GONE);
            if (entering) UiMotion.enter(empty,4);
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

    private void switchLayout() {
        int first = grid.getFirstVisiblePosition();
        grid.endStroke();
        reflow.clear();
        mosaic = !mosaic;
        app.prefs().edit().putBoolean(GRID_PREF,mosaic).apply();
        grid.mosaic(mosaic);
        tiles.notifyDataSetChanged();
        // GridView.setSelectionFromTop can resolve to INVALID_POSITION during a column change.
        if (!visible.isEmpty()) grid.setSelection(Math.max(0,first));
        UiMotion.enter(grid,6);
        scheduleNearby();
    }

    private void showOptions(View anchor) {
        hideKeyboard();
        var box = actions.menu();
        actions.option(box,mosaic ? R.drawable.ic_rows : R.drawable.ic_tiles,
                mosaic ? "以列表形式查看" : "以网格形式查看",this::switchLayout);
        actions.option(box,R.drawable.ic_refresh,"刷新",this::refresh);
        actions.option(box,R.drawable.ic_filter,filterMode == 0 ? "筛选" : "筛选 · "+FILTERS[filterMode].label(),() -> {
            var options = actions.menu();
            for (int i=0;i<FILTERS.length;i++) {
                int mode = i;
                var filter = i == 0 && !Favorites.BILI.equals(platform) ? new Filter("全部"+itemName(),R.drawable.ic_bookmark) : FILTERS[i];
                actions.option(options,filter.icon(),filter.label(),i == filterMode,() -> {
                    filterMode = mode;
                    filter(true);
                    UiMotion.enter(grid,4);
                });
            }
            actions.showMenu(anchor,options);
        });
        var pick = actions.option(box,R.drawable.ic_select,"选择",this::beginSelection);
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
                tile.selection(video,true,stagger ? LibrarySelection.delay(i) : 0);
        }
    }

    private boolean isXhs() { return Favorites.XHS.equals(platform); }
    private String itemName() { return isXhs() ? "笔记" : Favorites.BILI.equals(platform) ? "视频" : "作品"; }

    private String selectionTitle() {
        return selecting ? selected.isEmpty() ? "选择"+itemName() : "已选择 " + selected.size() + " 项" : "收藏夹";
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
        int widthDp = host.getResources().getConfiguration().screenWidthDp;
        int gap = widthDp < 360 || Ui.wide(host) && widthDp < 640 ? 8 : 12;
        for (String key : Favorites.PLATFORMS) {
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
                UiMotion.pop(tabs.getChildAt(Favorites.PLATFORMS.indexOf(key)));
            });
            tab.setTextSize(15);
            tab.setPadding(dp(gap),0,dp(gap),0);
            tab.setBackground(Ui.shape(active ? Ui.accent(host) : 0,22,host));
            tab.setTextColor(active ? Ui.onAccent(Ui.accent(host)) : Ui.muted(host));
            tab.setSelected(active);
            tab.setEnabled(!selecting);
            int width = ViewGroup.LayoutParams.WRAP_CONTENT;
            if (Favorites.DOUYIN.equals(key) || Favorites.BILI.equals(key)) {
                float labelWidth = Math.max(tab.getPaint().measureText("抖音"),tab.getPaint().measureText("B站"));
                width = Math.max(dp(48), (int)Math.ceil(labelWidth) + 2*dp(gap));
            }
            tabs.addView(tab,width,dp(44));
        }
        if (!folders.isEmpty() && !isXhs()) {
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
            LibrarySelection.swapBar(footer,selecting);
            updateSelection(selecting);
        } else updateActions();
    }

    private boolean actionsVisible, searchVisible;

    private void updateActions() {
        // A zero-result search must still let the user edit or clear the query.
        boolean searchable = !selecting && hasSnapshot && !items.isEmpty();
        if (searchVisible != searchable) {
            searchVisible = searchable;
            if (!searchable && search.hasFocus()) hideKeyboard();
            LibrarySelection.swapBar(searchBox,searchable);
        }
        empty.setSearchSpace(searchable);
        if (header.getChildAt(1) instanceof TextView label && !selectionTitle().contentEquals(label.getText())) {
            label.setText(selectionTitle());
            if (!grid.holding()) UiMotion.enter(label,3);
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

    private final class FavoriteSelection implements LibraryGrid.Selection {
        private boolean warned;
        public boolean enabled(int i) { return !transfers.active(visible.get(i).link()); }
        public boolean selected(int i) { return selected.containsKey(visible.get(i).link().workKey()); }
        public boolean setSelected(int i,boolean add) {
            var link = visible.get(i).link();
            String key = link.workKey();
            if (!add) return selected.remove(key) != null;
            if (selected.containsKey(key) || transfers.active(link)) return false;
            if (selected.size() >= BatchDownloads.LIMIT) {
                if (!warned) toast("一次最多下载 50 项");
                warned = true;
                return false;
            }
            selected.put(key,link);
            return true;
        }
        public void begin() {
            fillingSelection = warned = false;
            beginSelection();
        }
        public void changed() { updateSelection(false); }
        public void longPress(View cell,int i) {
            if (!selecting || !enabled(i)) showActions(cell,visible.get(i));
            else toggle(visible.get(i));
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
        grid.endStroke();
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
        if (confirmation != null) return;
        var dialog = new Confirmation(host,"重新下载"+itemName()+"？",
                "所选内容中有已保存的"+itemName()+"。继续后，这些"+itemName()+"会重新下载。");
        confirmation = dialog;
        dialog.action("确定",Ui.Tone.PRIMARY,() -> {
            if (isShowing() && selecting && ticket == version && links.equals(List.copyOf(selected.values())))
                enqueue(links);
        });
        dialog.cancelButton();
        dialog.setOnDismissListener(d -> { if (confirmation == dialog) confirmation = null; });
        dialog.show();
    }

    private void enqueue(List<ShareLink> links) {
        int count = app.batch.startFavorites(links);
        if (count < 0) { toast("下载队列还可加入 " + (BatchDownloads.LIMIT-app.batch.pending()) + " 项"); return; }
        if (count == 0) { toast("所选"+itemName()+"已在下载任务中"); return; }
        if (selecting) back();
        transferChanged();
    }

    private record Place(float x,float y,int coverOffset,float alpha,android.graphics.Bitmap image) {}

    /** Match visible works across a GridView recycle pass, including interrupted moves. */
    private final class Reflow implements android.view.ViewTreeObserver.OnPreDrawListener {
        final java.util.Map<String,Place> before = new java.util.HashMap<>();
        final List<View> leaving = new ArrayList<>();
        private boolean pending;

        void reset(View view) {
            view.animate().cancel();
            view.setTranslationX(0);
            view.setTranslationY(0);
            view.setAlpha(1);
        }

        void clear() {
            if (pending) grid.getViewTreeObserver().removeOnPreDrawListener(this);
            pending = false;
            before.clear();
            for (View view : leaving) {
                view.animate().cancel();
                grid.getOverlay().remove(view);
            }
            leaving.clear();
            for (int i=0;i<grid.getChildCount();i++) reset(grid.getChildAt(i));
        }

        void capture(List<Favorites.Video> next) {
            if (!UiMotion.canAnimate(grid)) return;
            var remaining = new java.util.HashSet<String>();
            for (var video : next) remaining.add(video.link().workKey());
            var positions = new java.util.HashMap<String,Place>();
            for (int i=0;i<grid.getChildCount();i++) {
                if (!(grid.getChildAt(i) instanceof Tile tile) || !(tile.getTag() instanceof Favorites.Video v)) continue;
                var bitmap = tile.cover.getDrawable() instanceof android.graphics.drawable.BitmapDrawable d ? d.getBitmap() : null;
                positions.put(v.link().workKey(),new Place(tile.getX(),tile.getY(),
                        tile.square ? 0 : ((View)tile.cover.getParent()).getTop(),tile.getAlpha(),bitmap));
            }
            clear();
            before.putAll(positions);
            for (var entry : before.entrySet()) {
                var place = entry.getValue();
                if (remaining.contains(entry.getKey()) || place.image() == null) continue;
                var ghost = new ImageView(host);
                ghost.setImageBitmap(place.image());
                ghost.setScaleType(ImageView.ScaleType.CENTER_CROP);
                ghost.setBackground(Ui.shape(Ui.soft(host),mosaic ? 24 : 13,host));
                ghost.setClipToOutline(true);
                int size = mosaic ? grid.getColumnWidth() : dp(50);
                int left = Math.round(place.x()), top = Math.round(place.y()) + place.coverOffset();
                ghost.layout(left,top,left+size,top+size);
                ghost.setAlpha(place.alpha());
                grid.getOverlay().add(ghost);
                leaving.add(ghost);
                ghost.animate().alpha(0).scaleX(.86f).scaleY(.86f).setDuration(165)
                        .setInterpolator(EASE).withEndAction(() -> {
                            grid.getOverlay().remove(ghost);
                            leaving.remove(ghost);
                        }).start();
            }
            pending = true;
            grid.getViewTreeObserver().addOnPreDrawListener(this);
        }

        @Override public boolean onPreDraw() {
            grid.getViewTreeObserver().removeOnPreDrawListener(this);
            pending = false;
            for (int i=0;i<grid.getChildCount();i++) {
                if (!(grid.getChildAt(i) instanceof Tile tile) || !(tile.getTag() instanceof Favorites.Video v)) continue;
                var old = before.get(v.link().workKey());
                reset(tile);
                if (old == null || Math.abs(old.y()-tile.getTop()) > 2*tile.getHeight()+dp(32)) {
                    tile.setAlpha(0);
                    tile.setTranslationY(dp(14));
                } else {
                    tile.setTranslationX(old.x()-tile.getLeft());
                    tile.setTranslationY(old.y()-tile.getTop());
                    tile.setAlpha(old.alpha());
                }
                if (tile.getTranslationX()!=0 || tile.getTranslationY()!=0 || tile.getAlpha()!=1)
                    tile.animate().translationX(0).translationY(0).alpha(1).setDuration(340).setInterpolator(EASE).start();
            }
            before.clear();
            return true;
        }
    }

    private final class Tiles extends BaseAdapter {
        public int getCount() { return visible.size(); }
        public Favorites.Video getItem(int i) { return visible.get(i); }
        public long getItemId(int i) { return i; }

        public View getView(int i,View recycled,ViewGroup parent) {
            var video = getItem(i);
            int size = mosaic ? Math.max(dp(64),grid.getColumnWidth()) : ViewGroup.LayoutParams.WRAP_CONTENT;
            Tile tile = recycled instanceof Tile t && t.square == mosaic ? t : new Tile(mosaic);
            tile.bind(video,size);
            return tile;
        }
    }

    private final class Tile extends LibrarySelection.Tile {
        final DownloadSymbol symbol = new DownloadSymbol(dp(16), android.graphics.Color.WHITE);
        FavoriteDownloads.Badge lastBadge;
        final boolean square;
        final ImageView cover, placeholder, kind;
        final LinearLayout labels;
        final TextView metadata;
        final FavoriteSkeleton skeleton;
        FavoriteStore boundStore;
        final TextView title, badge, photoLabel;
        Tile(boolean square) {
            super(FavoriteLibrary.this.host,square);
            this.square = square;
            var thumbnail = square ? this : new FrameLayout(host);
            thumbnail.setBackground(Ui.shape(Ui.soft(host),square ? 24 : 13,host));
            thumbnail.setClipToOutline(true);
            placeholder = new ImageView(host);
            placeholder.setColorFilter(Ui.muted(host));
            int edge = dp(square ? 36 : 24);
            thumbnail.addView(placeholder,new FrameLayout.LayoutParams(edge,edge,Gravity.CENTER));
            cover = new ImageView(host);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumbnail.addView(cover,-1,-1);
            kind = new ImageView(host);
            if (square) {
                labels = null;
                metadata = null;
                var gradient = new View(host);
                gradient.setBackground(new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0x00000000,0x99000000}));
                addView(gradient,new FrameLayout.LayoutParams(-1,dp(62),Gravity.BOTTOM));
                kind.setImageResource(R.drawable.ic_play_file);
                kind.setColorFilter(android.graphics.Color.WHITE);
                kind.setBackground(Ui.shape(0x44000000,16,host));
                kind.setContentDescription("视频");
                var caption = Ui.row(host);
                caption.setGravity(Gravity.CENTER_VERTICAL);
                caption.addView(kind,dp(28),dp(28));
                photoLabel = Ui.text(host,"图文",12,0xffffffff);
                photoLabel.setGravity(Gravity.CENTER);
                photoLabel.setSingleLine();
                photoLabel.setIncludeFontPadding(false);
                photoLabel.setTypeface(android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL));
                photoLabel.setBackground(Ui.shape(0x38ffffff,5,host));
                photoLabel.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_favorite_photos,0,0,0);
                photoLabel.setCompoundDrawablePadding(dp(3));
                photoLabel.setPadding(dp(5),0,dp(5),0);
                caption.addView(photoLabel,-2,dp(23));
                title = Ui.text(host,"",13,0xffffffff);
                title.setSingleLine();
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                title.setGravity(Gravity.CENTER_VERTICAL);
                var text = new LinearLayout.LayoutParams(0,dp(28),1);
                text.setMarginStart(dp(6));
                caption.addView(title,text);
                var t = new FrameLayout.LayoutParams(-1,dp(28),Gravity.BOTTOM);
                t.setMargins(dp(10),0,dp(10),dp(10));
                addView(caption,t);
            } else {
                photoLabel = null;
                var row = Ui.row(host);
                row.addView(thumbnail,dp(50),dp(50));
                labels = Ui.column(host);
                title = Ui.heading(host,"",15);
                title.setMaxLines(2);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                labels.addView(title);
                var sub = Ui.row(host);
                kind.setColorFilter(Ui.muted(host));
                sub.addView(kind,dp(15),dp(15));
                metadata = Ui.text(host,"",13,Ui.muted(host));
                metadata.setSingleLine();
                metadata.setEllipsize(android.text.TextUtils.TruncateAt.END);
                metadata.setPaddingRelative(dp(4),0,0,0);
                sub.addView(metadata,new LinearLayout.LayoutParams(0,-2,1));
                labels.addView(sub);
                row.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
                addView(row,-1,-2);
            }
            skeleton = new FavoriteSkeleton(host);
            thumbnail.addView(skeleton,-1,-1);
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
            if (square) {
                var label = new FrameLayout.LayoutParams(-2,dp(26),Gravity.TOP|Gravity.START);
                label.setMarginStart(dp(10));
                label.topMargin = dp(12);
                addView(badge,label);
            } else {
                // Reserve space in the row instead of obscuring a small cover or the selection mark.
                var row = (LinearLayout)labels.getParent();
                row.addView(badge,-2,dp(26));
            }
            finishContent();
        }
        void bind(Favorites.Video video,int side) {
            if (getLayoutParams() == null || getLayoutParams().height != side)
                setLayoutParams(new AbsListView.LayoutParams(-1,side));
            var store = app.sessions.favorites(platform);
            boolean same = store == boundStore && video.equals(getTag());
            boolean sameWork = store == boundStore && getTag() instanceof Favorites.Video old && old.link().workKey().equals(video.link().workKey());
            boundStore = store;
            if (!sameWork) reflow.reset(this);
            if (!same) {
                setTag(video);
                title.setText(video.title());
                if (square) {
                    kind.setVisibility(video.photo() ? View.GONE : View.VISIBLE);
                    photoLabel.setVisibility(video.photo() ? View.VISIBLE : View.GONE);
                } else {
                    kind.setImageResource(video.photo() ? R.drawable.ic_favorite_photos : R.drawable.ic_play_file);
                    String type = video.photo() ? "图文" : "视频";
                    metadata.setText(android.text.TextUtils.isEmpty(video.author()) ? type : type + " · " + video.author());
                }
                var previous = reflow.before.get(video.link().workKey());
                var image = previous == null ? null : previous.image();
                if (!sameWork && image != null) cover.setImageBitmap(image);
                FavoriteCovers.bind(cover,placeholder,video,store,sameWork || image != null,skeleton);
            }
            if (!same) lastBadge = null;
            selection(video,same && isAttachedToWindow(),0);
        }

        void selection(Favorites.Video video,boolean animate,int delay) {
            boolean selectable = selecting && !transfers.active(video.link());
            boolean chosen = selectable && selected.containsKey(video.link().workKey());
            boolean changed = setChoice(selecting,chosen,!transfers.active(video.link()),animate,delay);
            int max = square ? Math.max(dp(54),getLayoutParams().height-dp(selecting ? 54 : 20)) : dp(84);
            if (!square && changed) {
                labels.setPaddingRelative(dp(14),dp(6),dp(4),dp(6));
                ((View)labels.getParent()).setPaddingRelative(0,0,dp(selecting ? 48 : 0),0);
            }
            if (!changed && lastBadge != null && badge.getMaxWidth() == max) return;
            if (badge.getMaxWidth() != max) badge.setMaxWidth(max);
            updateBadge(video,false);
        }

        @Override protected void onDetachedFromWindow() {
            reflow.reset(this);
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
                symbol.setDone(done);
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
            setContentDescription(video.title() + (video.photo() ? "，图文，" : "，视频，") + video.author()
                    + (spoken.isEmpty() ? "" : "，" + spoken) + (checked ? "，已选择" : selecting && state.active() ? "，不可选择" : ""));
        }
    }
}
