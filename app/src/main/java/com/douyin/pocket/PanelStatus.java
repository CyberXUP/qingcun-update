package com.douyin.pocket;

/** The collapsed and expanded headers share the same state, including while cross-fading. */
enum PanelStatus {
    LINK, EMPTY, READING, LOGIN, WAITING, PARSING, CHOOSING, DOWNLOADING, PAUSED, CANCELLED, FAILED, SAVED;

    // A previous card can still have a primary action below an idle clipboard heading.
    boolean allowsUpdate(boolean hasWork, boolean hasCard, boolean hasAction) {
        return (this == LINK || this == EMPTY) && !hasWork && !hasCard && !hasAction;
    }

    static PanelStatus transfer(boolean paused, boolean cancelled) {
        return cancelled ? CANCELLED : paused ? PAUSED : DOWNLOADING;
    }
}
