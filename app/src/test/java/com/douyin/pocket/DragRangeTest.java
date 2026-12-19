package com.douyin.pocket;

import static org.junit.Assert.*;
import java.util.BitSet;
import java.util.Random;
import org.junit.Test;

public class DragRangeTest {
    static class Items implements DragRange.Target {
        final BitSet picked = new BitSet(), blocked = new BitSet();
        int limit = Integer.MAX_VALUE;
        public boolean selected(int position) { return picked.get(position); }
        public boolean setSelected(int i,boolean selected) {
            if (blocked.get(i) || picked.get(i)==selected || selected && picked.cardinality()>=limit) return false;
            picked.set(i,selected);
            return true;
        }
    }

    @Test public void crossAnchorPreservesExistingPicksAndSkipsDownloads() {
        var items = new Items();
        items.picked.set(8);
        items.blocked.set(4);
        var stroke = new DragRange(items,6);
        stroke.move(12);
        assertEquals(7,items.picked.cardinality());
        stroke.move(2);
        assertEquals("{2, 3, 5, 6, 8}",items.picked.toString());
        stroke.cancel();
        assertEquals("{8}",items.picked.toString());
    }

    @Test public void deselectionLeavesOriginalGapsOnReturn() {
        var items = new Items();
        items.picked.set(3,10);
        items.picked.clear(7);
        var stroke = new DragRange(items,9);
        stroke.move(0);
        assertTrue(items.picked.isEmpty());
        stroke.move(8);
        assertEquals("{3, 4, 5, 6}",items.picked.toString());
        stroke.cancel();
        assertEquals("{3, 4, 5, 6, 8, 9}",items.picked.toString());
    }

    @Test public void limitsApplyInTheDirectionOfTravel() {
        var items = new Items();
        items.limit = 50;
        items.picked.set(500,548);
        items.blocked.set(199);
        var stroke = new DragRange(items,200);
        stroke.move(0);
        assertEquals(50,items.picked.cardinality());
        assertTrue(items.selected(198));
        stroke.move(400);
        assertEquals(50,items.picked.cardinality());
        assertFalse(items.selected(198));
        assertTrue(items.selected(201));
        stroke.cancel();
        assertEquals(48,items.picked.cardinality());
    }

    @Test public void fastJumpsAndReversalsMatchOriginalSnapshot() {
        var rng = new Random(317);
        for (int run=0;run<250;run++) {
            var items = new Items();
            items.limit = run%2==0 ? 50 : Integer.MAX_VALUE;
            for (int i=0;i<300;i++) {
                if (rng.nextInt(6)==0) items.blocked.set(i);
                else if (rng.nextInt(8)==0) items.setSelected(i,true);
            }
            int start = rng.nextInt(300);
            items.blocked.clear(start);
            var original = (BitSet)items.picked.clone();
            var stroke = new DragRange(items,start);
            for (int k=0;k<100;k++) {
                int end = rng.nextInt(300);
                stroke.move(end);
                var expected = (BitSet)original.clone();
                int step = start > end ? -1 : 1;
                for (int i=start;i!=end+step;i+=step) {
                    if (items.blocked.get(i)) continue;
                    if (original.get(start)) expected.clear(i);
                    else if (expected.cardinality()<items.limit) expected.set(i);
                }
                assertEquals(expected,items.picked);
            }
            stroke.cancel();
            assertEquals(original,items.picked);
        }
    }
}
