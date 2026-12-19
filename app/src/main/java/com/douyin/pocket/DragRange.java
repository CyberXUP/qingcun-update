package com.douyin.pocket;

import java.util.BitSet;

/** Only undo changes made by this stroke. Holes, prior selections and limits are preserved. */
final class DragRange {
    interface Target {
        boolean selected(int position);
        boolean setSelected(int position,boolean selected);
    }

    private final Target target;
    private final int anchor;
    private final boolean adding;
    private final BitSet changed = new BitSet();
    private int end;

    DragRange(Target target,int anchor) {
        this.target = target;
        this.anchor = end = anchor;
        adding = !target.selected(anchor);
        apply(anchor);
    }

    private void apply(int position) {
        if (target.setSelected(position,adding)) changed.set(position);
    }

    private void restore(int position) {
        if (changed.get(position)) {
            target.setSelected(position,!adding);
            changed.clear(position);
        }
    }

    void move(int position) {
        int step = Integer.compare(position,end);
        while (end != position) {
            if (Integer.compare(anchor,end) == step) restore(end);
            end += step;
            if (Integer.compare(end,anchor) == step) apply(end);
        }
    }

    void cancel() {
        move(anchor);
        restore(anchor);
    }
}
