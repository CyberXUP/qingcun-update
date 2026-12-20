package com.douyin.pocket;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Reads the signed-in user's 收藏 tab through the site's normal profile navigation. */
final class XhsFavorites {
    private XhsFavorites() {}
    private static final List<Favorites.Folder> ALL = List.of(new Favorites.Folder("","全部收藏"));
    private static final String ORIGIN = "https://www.xiaohongshu.com";

    static boolean trusted(String url) {
        return url != null && url.startsWith(ORIGIN + "/");
    }

    interface Reader { JSONObject step() throws Exception; }

    static FavoriteStore.Snapshot read(Reader reader, FavoriteStore.Snapshot cached,
                                       Consumer<FavoriteStore.Snapshot> front) throws Exception {
        return read(reader,cached,front,page -> {},() -> {});
    }

    static FavoriteStore.Snapshot read(Reader reader,FavoriteStore.Snapshot cached,
                                       Consumer<FavoriteStore.Snapshot> front,
                                       Consumer<List<Favorites.Video>> covers,Runnable verifiedEnd) throws Exception {
        var notes = new LinkedHashMap<String,Favorites.Video>();
        int published = 0, idle = 0, stableBottom = 0, expected = -1;
        String phase = "", lastBottom = "";
        // Some profiles render no footer. Only a count or explicit end can remove old rows.
        for (int i = 0; i < 900 && idle < 32; i++) {
            if (i > 0) Thread.sleep(425);
            JSONObject page = reader.step();
            String state = page.getString("state");
            if ("guest".equals(state)) throw new Favorites.LoginRequired();
            if (!phase.equals(state)) { idle = 0; phase = state; }
            idle++;
            if ("profile".equals(state) || "tab".equals(state) || "waiting".equals(state)) {
                stableBottom = 0;
                continue;
            }
            if ("empty".equals(state) && notes.isEmpty()) {
                verifiedEnd.run();
                return new FavoriteStore.Snapshot(ALL,0,List.of());
            }
            if (!"list".equals(state)) throw incomplete();
            var cards = page.getJSONArray("cards");
            int before = notes.size();
            var fresh = new java.util.ArrayList<Favorites.Video>();
            for (int k = 0; k < cards.length(); k++) {
                var note = parse(cards.getJSONObject(k));
                var previous = notes.put(note.link().workKey(),note);
                if (previous == null || previous.cover().isEmpty()) fresh.add(note);
            }
            covers.accept(fresh);
            if (notes.size() > before) idle = 0;
            if (notes.isEmpty()) throw incomplete();
            int total = page.optInt("total",-1);
            if (total > 0) expected = total;
            if (expected > 0 && notes.size() > expected) expected = -1;
            if (notes.size() == expected || page.optBoolean("end") && expected < 0) {
                verifiedEnd.run();
                return new FavoriteStore.Snapshot(ALL,0,List.copyOf(notes.values()));
            }

            // Let lazy loading settle for several polls. A scroll, a new card or a live
            // loading indicator starts the wait over. Never infer completion from timeout.
            String bottom = page.optString("bottomKey","");
            if (bottom.isEmpty() || !bottom.equals(lastBottom) || before != notes.size()
                    || page.optBoolean("busy") || expected > 0) stableBottom = 0;
            else if (++stableBottom >= 9) {
                var current = List.copyOf(notes.values());
                var retained = cached == null ? current : Favorites.mergeFirst(cached.videos(),current);
                return new FavoriteStore.Snapshot(ALL,0,retained);
            }
            lastBottom = bottom;
            if (published == 0 || notes.size() - published >= 12 || idle == 2 && notes.size() > published) {
                var current = List.copyOf(notes.values());
                published = current.size();
                var shown = cached == null ? current : Favorites.mergeFirst(cached.videos(),current);
                // A pending import restarts at the top, since the site has no stable page cursor.
                front.accept(new FavoriteStore.Snapshot(ALL,0,shown,null,"",published,Set.of(),"0"));
            }
        }
        throw incomplete();
    }

    private static IOException incomplete() { return new IOException("小红书收藏尚未同步完成"); }

    static Favorites.Video parse(JSONObject card) throws IOException {
        String url = card.optString("url");
        ShareLink link = trusted(url) && url.length() <= 8192 ? ShareLink.fromUrl(url) : null;
        if (link == null || !link.videoId().matches("[0-9a-fA-F]{24}")) throw incomplete();
        String cover = card.optString("cover");
        if (cover.startsWith("http://")) cover = "https://" + cover.substring(7);
        try { NetworkTargets.media(cover,Favorites.XHS,false); }
        catch (IOException ignored) { cover = ""; }
        boolean photo = !card.optBoolean("video");
        String title = card.optString("title").strip();
        if (title.isEmpty()) title = photo ? "图文笔记" : "视频笔记";
        return new Favorites.Video(link,title,card.optString("author").strip(),cover,photo);
    }

    // Read the same account status as LoginSessions. Never return the account ID, cookies
    // or page state to the caller. Only accept cards from a positively selected 收藏 tab.
    static final String STEP = """
        (() => {
          const wait = {state:'waiting'}, error = {state:'error'};
          if (location.origin !== 'https://www.xiaohongshu.com') return error;
          const unwrap = v => v && v.value !== undefined ? v.value : v;
          const me = unwrap(unwrap(window.__INITIAL_STATE__?.user)?.userInfo);
          if (me?.guest === true) return {state:'guest'};
          const id = me?.userId || me?.user_id;
          if (me?.guest !== false || !/^[a-f0-9]{24}$/i.test(id)) return wait;
          const path = '/user/profile/' + id;
          const shown = n => n.getClientRects().length && getComputedStyle(n).visibility !== 'hidden'
                            && !n.closest('[hidden],[aria-hidden=true]');
          if (location.pathname === '/explore' || location.pathname === '/') {
            const mine = [...document.links].find(a => a.origin === location.origin && a.pathname === path);
            location.assign(mine ? mine.href : path);
            return {state:'profile'};
          }
          if (location.pathname.replace(/[/]$/,'') !== path) return error;
          const label = n => n.textContent.replace(/[\\s,，]/g,'');
          const tabs = [...document.querySelectorAll('[role=tab],.reds-tab-item,.tab-item,.user-tab,.tab')];
          const count = /^收藏(?:夹)?(?:[（(]?([0-9]+)(?:条|篇)?[）)]?)?$/;
          const tab = tabs.find(n => shown(n) && count.test(label(n)));
          if (!tab) return wait;
          const total = Number(label(tab).match(count)[1] || -1);
          const cardSelector = 'section.note-item,.note-item,[data-note-id]';
          const active = tab.getAttribute('aria-selected') === 'true'
              || /(^|[ -])(active|selected|checked)($| )/.test(tab.className);
          if (!active) {
            if (!window.__qcCollectClick) {
              window.__qcCollectClick = {at:Date.now(), old:new WeakSet(document.querySelectorAll(cardSelector))};
              tab.click();
            }
            return {state:'tab'};
          }
          const change = window.__qcCollectClick;
          if (change && Date.now()-change.at < 650) return {state:'tab'};
          const panel = document.getElementById(tab.getAttribute('aria-controls') || 'userCollectFeeds')
              || document.querySelector('#userCollectedFeeds,.collect-feeds,[data-tab="collect"][role=tabpanel]');
          if (panel && !shown(panel)) return wait;
          const root = panel || tab.closest('.user-page,.user-page-container,main') || document.body;
          const eligible = n => shown(n) && !n.closest('#userPostedFeeds,#userLikedFeeds,.recommend-container,.recommend-list');
          const inRoot = sel => [...root.querySelectorAll(sel)].filter(eligible);
          const rows = inRoot(cardSelector);
          if (!panel && change && rows.some(n => change.old.has(n))) return wait;
          const outsideCard = n => !n.closest(cardSelector);
          const notices = inRoot('.loading,.loading-container,.end-container,.end,.no-more,.no-more-text,.feeds-end,[class*=no-more],.error,.error-container,[role=status],[role=alert]').filter(outsideCard);
          if (notices.some(n => /加载失败|网络异常|点击重试|重新加载|请求失败|请稍后重试/.test(label(n)))) return error;
          const tail = notices.some(n => /没有更多|到底了|已经到底|全部加载完|theend|没有啦|已加载全部|已全部显示/.test(label(n).toLowerCase()));
          // A persistent, empty .loading wrapper is also used as a scroll sentinel.
          // Only visible activity should prevent a stationary list from settling.
          const busy = !tail && (inRoot('[aria-busy=true],[role=progressbar],.loading .spinner,.loading-container .spinner')
              .some(n => outsideCard(n) && getComputedStyle(n).opacity !== '0')
              || notices.some(n => /正在加载|加载中/.test(label(n)) || n.matches('.loading')
                  && n.getAnimations({subtree:true}).some(a => a.playState === 'running')));
          if (!rows.length) {
            const empty = inRoot('.empty,.empty-container,.empty-state,.no-content,.empty-text,[class*=empty]')
                .some(n => /还没.*收藏|暂无收藏|没有收藏|还未收藏|还没有内容|暂无内容|这里空空如也/.test(label(n)));
            return empty && !busy ? {state:'empty'} : wait;
          }
          const cards = [];
          const seen = window.__qcSeenNotes || (window.__qcSeenNotes = new Map());
          let missing = false;
          for (const row of rows) {
            const links = [...row.querySelectorAll('a[href]')].filter(a => a.origin === location.origin);
            let url = '', key = '';
            for (const a of links) {
              const match = a.pathname.match(/^[/](?:explore|discovery[/]item|user[/]profile[/][a-f0-9]{24})[/]([a-f0-9]{24})[/]?$/i);
              if (!match || (url && !a.search)) continue;
              key = match[1];
              url = location.origin + '/explore/' + key + a.search;
              if (a.search) break;
            }
            if (!url) { missing = true; continue; }
            const img = row.querySelector('.cover img,img.cover,picture img,img:not(.avatar)');
            const variants = (img?.srcset || '').split(',').map(v => v.trim().split(/ +/))
                .filter(([u,w]) => u.startsWith('https://') && /^[0-9]+w$/.test(w) && parseInt(w) <= 640)
                .sort((a,b) => Math.abs(parseInt(a[1])-240) - Math.abs(parseInt(b[1])-240));
            const cover = variants[0]?.[0] || [img?.dataset.src,img?.currentSrc,img?.src]
                .find(u => u?.startsWith('https://')) || '';
            const title = (row.querySelector('.title,.note-title')?.textContent || img?.alt || '').trim().slice(0,300);
            const author = (row.querySelector('.author .name,.author-name,.nickname,.author-wrapper .name')?.textContent || '').trim().slice(0,100);
            const video = !!row.querySelector('video,.play-icon,.video-icon,.play-icon-container,[class*=video-play],use[href*=play]');
            const ready = cover.startsWith('http');
            if (cards.length >= 80 || (seen.has(key) && (seen.get(key) || !ready))) continue;
            cards.push({url,title,author,video,cover:ready ? cover.slice(0,4096) : ''});
            seen.set(key,ready);
          }
          const last = rows[rows.length-1];
          let scroll = last.parentElement;
          while (scroll && scroll !== document.body && !(scroll.scrollHeight > scroll.clientHeight + 2
              && /auto|scroll/.test(getComputedStyle(scroll).overflowY))) scroll = scroll.parentElement;
          if (!scroll || scroll === document.body) scroll = document.scrollingElement;
          if (!scroll || scroll.clientHeight <= 0) return wait;
          const bottom = scroll.scrollTop + scroll.clientHeight >= scroll.scrollHeight - 4;
          const drained = cards.length < 80;
          if (!bottom && drained) scroll.scrollTop += Math.max(240,scroll.clientHeight * 0.9);
          if (!cards.length && !seen.size) return wait;
          const bottomKey = bottom && drained ? [scroll.scrollHeight,rows.length,seen.size].join(':') : '';
          return {state:'list',cards,total,busy,bottomKey,end:!!bottomKey && tail && !busy && !missing};
        })()
        """;
}
