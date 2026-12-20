package com.douyin.pocket;

/** Main-thread state shared by launcher, overlay and home. No Activity or window is retained. */
final class UpdateChecks {
    enum Entry { HOME, OVERLAY, MANUAL }
    record Result(UpdateFeed feed, boolean manual, boolean download) {}

    private boolean launched;
    boolean hasLaunched() { return launched; }
    private Entry checking;
    private UpdateFeed badge;
    private Result pending;

    // Coalesce concurrent requests. A manual check always gets an explicit answer.
    boolean begin(Entry entry, boolean enabled) {
        launched = true;
        if (entry != Entry.MANUAL && !enabled) return false;
        boolean start = checking == null;
        if (checking != Entry.MANUAL) checking = entry;
        if (pending != null && !pending.manual()) pending = null;
        return start;
    }

    void finish(UpdateFeed feed, long installed, boolean enabled, int skipped) {
        Entry entry = checking;
        checking = null;
        boolean newer = feed != null && feed.code() > installed;
        boolean notify = enabled && newer && feed.code() != skipped;
        if (!enabled || feed != null && !notify) badge = null;
        else if (notify && badge != null) badge = feed;
        if (pending != null && pending.download()) return;
        if (entry == Entry.MANUAL) {
            pending = new Result(feed, true, false);
        } else if (notify && entry == Entry.OVERLAY) {
            badge = feed;
        } else if (notify && entry == Entry.HOME && pending == null) {
            pending = new Result(feed, false, false);
        }
    }

    UpdateFeed badge() { return badge; }

    void openHome(int version, boolean download) {
        if (badge != null && version == badge.code())
            pending = new Result(badge, true, download);
        else if (checking == Entry.OVERLAY) checking = Entry.HOME;
    }

    Result take() {
        var result = pending;
        pending = null;
        return result;
    }

    void disable() {
        badge = null;
        if (pending != null && !pending.manual()) pending = null;
    }

    void ignore(int version) {
        if (badge != null && badge.code() == version) badge = null;
        if (pending != null && pending.feed() != null && pending.feed().code() == version) pending = null;
    }
}
