package com.douyin.pocket;

import java.util.function.BooleanSupplier;

/** Shared by all folders and syncs of one local login generation. */
final class FavoriteCoverPolicy {
    static final int LIMIT = 50;
    private final BooleanSupplier limited;
    private final java.util.function.IntPredicate reserve;
    private int spent;

    FavoriteCoverPolicy(BooleanSupplier limited,int spent,java.util.function.IntPredicate reserve) {
        this.limited = limited;
        this.spent = spent;
        this.reserve = reserve;
    }

    // Called on a worker immediately before sending a new background request.
    // Local hits, deduplicated requests and visible cells never spend this allowance.
    synchronized boolean permit(boolean initialImport) {
        if (!limited.getAsBoolean()) return true;
        if (!initialImport) return false;
        if (spent >= LIMIT || !reserve.test(spent+1)) return false;
        spent++;
        return true;
    }

    record Window(int start,int end) {}
    static Window window(int first,int count,int columns,int total) {
        if (total<=0 || count<=0 || first<0 || first>=total) return new Window(0,0);
        // One row before the visible cells and two rows ahead, including landscape grids.
        int row = Math.max(1,columns);
        return new Window(Math.max(0,first-row),Math.min(total,first+count+2*row));
    }
}
