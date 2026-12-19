package com.douyin.pocket;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** Shared quality and album controls. */
final class MediaPicker {
    private MediaPicker() {}

    static final class Video extends LinearLayout {
        private final MediaInfo info;
        private final int[] resolutions;
        private int choice;
        private Runnable changed;

        Video(Context c, MediaInfo media, int initial, java.util.function.IntConsumer save) {
            super(c);
            info = media;
            setGravity(Gravity.CENTER_VERTICAL);
            int source = Math.max(0,Math.min(initial,media.variants().size()-1));
            resolutions = media.variants().stream().mapToInt(PocketApp::edge).distinct().sorted().toArray();
            choice = java.util.Arrays.binarySearch(resolutions,PocketApp.edge(media.variants().get(source)));
            String[] labels = java.util.Arrays.stream(resolutions)
                    .mapToObj(edge -> edge>0 ? edge+"p" : "平台默认").toArray(String[]::new);
            var group = Ui.column(c);
            var menu = new SettingsUi(c,group);
            var row = menu.choice(group,"画质",labels,choice,SettingsUi.Style.QUALITY,i -> {
                choice=i;
                if (changed!=null) changed.run();
            });
            row.setMinimumHeight(Ui.dp(c,44));
            row.setPaddingRelative(Ui.dp(c,14),0,Ui.dp(c,12),0);
            group.setBackground(Ui.shape(c instanceof OverlayService ? 0x26ffffff : Ui.soft(c),23,c));
            group.setClipToOutline(true);
            var lp = new LayoutParams(0,-2,1);
            lp.setMarginEnd(Ui.dp(c,12));
            addView(group,lp);
            var download = Ui.iconAction(c,R.drawable.ic_export_copy,"下载视频",
                    v -> TransferMotion.start(v,media,() -> save.accept(selected())));
            int surface = Ui.accent(c);
            download.setBackground(Ui.shape(surface,22,c));
            download.setImageTintList(ColorStateList.valueOf(Ui.onAccent(surface)));
            addView(download);
        }

        int selected() {
            return PocketApp.of(getContext()).atResolution(info,resolutions[choice]);
        }
        void onSelectionChanged(Runnable listener) { changed = listener; }
    }


    /** Thumbnail grid of album slots with checkboxes and select-all. */
    static final class Album extends LinearLayout {
        private final boolean[] chosen;
        private final List<CheckBox> boxes = new ArrayList<>();
        private final Button all;
        private boolean changingAll;
        private Runnable changed;

        Album(Context c, MediaInfo info, int columns, int textColor, Runnable changed) {
            this(c, info, columns, textColor, null, changed);
        }

        Album(Context c, MediaInfo info, int columns, int textColor, int[] initial, Runnable changed) {
            super(c);
            this.changed = changed;
            setOrientation(VERTICAL);
            int n = info.images().size();
            chosen = new boolean[n];
            if (initial == null) java.util.Arrays.fill(chosen, true);
            else for (int index : initial) {
                if (index >= 0 && index < n) chosen[index] = true;
            }
            var head = Ui.row(c);
            var title = Ui.label(c, info.albumSummary()); title.setTextColor(muted(textColor));
            head.addView(title, new LayoutParams(0, -2, 1));
            all = Ui.action(c, "全选", false, this::toggleAll);
            head.addView(all, new LayoutParams(-2, -2));
            addView(head);
            LinearLayout row = null;
            for (int i = 0; i < n; i++) {
                if (i % columns == 0) {
                    row = Ui.row(c);
                    var rp = new LayoutParams(-1, -2); rp.topMargin = Ui.dp(c, 6);
                    addView(row, rp);
                }
                var image = info.images().get(i);
                var cell = new Square(c);
                cell.setBackground(Ui.shape(Ui.soft(c), 10, c));
                cell.setClipToOutline(true);
                var thumb = new ImageView(c);
                thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumb.setContentDescription("第 " + (i + 1) + " 项" + (image.isMotion() ? "（动态照片）" : ""));
                cell.addView(thumb, new FrameLayout.LayoutParams(-1, -1));
                PreviewImages.load(thumb, image.previewUrl(), info.referer());
                var number = Ui.text(c, (image.isMotion() ? "◉ " : "") + (i + 1), 11, Color.WHITE);
                number.setBackground(Ui.shape(0x88000000, 8, c));
                number.setPadding(Ui.dp(c, 6), Ui.dp(c, 1), Ui.dp(c, 6), Ui.dp(c, 1));
                var np = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
                np.setMargins(Ui.dp(c, 4), 0, 0, Ui.dp(c, 4));
                cell.addView(number, np);
                var box = new CheckBox(c);
                box.setChecked(chosen[i]);
                box.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},
                        new int[]{Ui.accent(c),Ui.muted(c)}));
                box.setContentDescription("选择第 " + (i + 1) + " 项");
                box.setBackground(Ui.shape(Ui.dark(c) ? 0xcc161616 : 0xccffffff, 12, c));
                box.setScaleX(.9f); box.setScaleY(.9f);
                int index = i;
                UiMotion.press(cell,.97f);
                box.setOnCheckedChangeListener((b, on) -> {
                    chosen[index] = on;
                    if (UiMotion.canAnimate(b)) UiMotion.pop(b);
                    if (!changingAll) update();
                });
                cell.setOnClickListener(v -> box.toggle());
                boxes.add(box);
                cell.addView(box, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
                var cp = new LayoutParams(0, -2, 1);
                cp.rightMargin = Ui.dp(c, (i % columns) == columns - 1 ? 0 : 6);
                row.addView(cell, cp);
            }
            if (row != null) for (int k = n % columns == 0 ? columns : n % columns; k < columns; k++) {
                var cp = new LayoutParams(0, 1, 1); cp.rightMargin = Ui.dp(c, k == columns - 1 ? 0 : 6);
                row.addView(new View(c), cp);
            }
            update();
        }

        private void toggleAll() {
            boolean target = count() != chosen.length;
            changingAll = true;
            for (var box : boxes) box.setChecked(target);
            changingAll = false;
            update();
        }

        private void update() {
            boolean everything = count() == chosen.length;
            all.setText(everything ? "取消全选" : "全选");
            Ui.select(all, everything);
            if (changed != null) changed.run();
        }

        void onSelectionChanged(Runnable listener) { changed = listener; }
        int count() { int n = 0; for (boolean b : chosen) if (b) n++; return n; }
        int total() { return chosen.length; }
        int[] selection() {
            int[] out = new int[count()]; int k = 0;
            for (int i = 0; i < chosen.length; i++) if (chosen[i]) out[k++] = i;
            return out;
        }
    }

    private static final class Square extends FrameLayout {
        Square(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) { super.onMeasure(w, w); }
    }

    static int muted(int textColor) {
        if (textColor == OverlayAppearance.INK) return 0xff242424;
        return (Color.alpha(textColor) * 204 / 255) << 24 | (textColor & 0xFFFFFF);
    }
}
