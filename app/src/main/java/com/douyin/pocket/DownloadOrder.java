package com.douyin.pocket;

import java.util.concurrent.atomic.AtomicLong;

/** Shared creation order for parsed rows and transfers shown together in download lists. */
final class DownloadOrder {
    private static final AtomicLong NEXT = new AtomicLong();

    private DownloadOrder() {}

    static long next() { return NEXT.incrementAndGet(); }
}
