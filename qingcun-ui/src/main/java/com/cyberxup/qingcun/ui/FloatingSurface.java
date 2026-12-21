package com.cyberxup.qingcun.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.LruCache;
import android.view.View;
import static com.cyberxup.qingcun.ui.Controls.dp;

/** One silhouette per control. Draw a cached shadow even on devices with elevation shadows off. */
public final class FloatingSurface {
    private FloatingSurface() {}

    // Stretch only the center strip so a morphing circle never reallocates a shadow per frame.
    private static final LruCache<Long,Bitmap> CACHE = new LruCache<>(3*1024*1024) {
        @Override protected int sizeOf(Long key,Bitmap bitmap) { return bitmap.getAllocationByteCount(); }
    };

    private static Bitmap mask(int height,int pad) {
        long key = ((long)height << 32) | pad;
        Bitmap image = CACHE.get(key);
        if (image != null) return image;
        int cap = height/2 + pad;
        image = Bitmap.createBitmap(2*cap+2,height+2*pad,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = height/2f;
        var bounds = new RectF(pad,pad,image.getWidth()-pad,height+pad);
        brush.setShadowLayer(pad*.67f,0,pad*.13f,0x1a000000);
        canvas.drawRoundRect(bounds,r,r,brush);
        brush.setShadowLayer(pad*.22f,0,pad*.05f,0x06000000);
        canvas.drawRoundRect(bounds,r,r,brush);
        brush.clearShadowLayer();
        brush.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        // Clear antialias pixels of the casting shape as well, avoiding a dark ring at the edge.
        bounds.inset(-1f,-1f);
        canvas.drawRoundRect(bounds,r+1f,r+1f,brush);
        CACHE.put(key,image);
        return image;
    }

    private static final class Face extends GradientDrawable {
        final int pad;
        final Rect source = new Rect(), target = new Rect();
        final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

        Face(Context c,int fill,boolean dark) {
            pad = dp(c,18);
            setColor(fill);
            setCornerRadius(dp(c,32));
            setStroke(Math.max(1,dp(c,.5f)),dark ? 0x26ffffff : 0x07ffffff);
            paint.setAlpha(dark ? 255 : 212);
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.height()>0 && b.width()>=b.height() && b.height()<=pad*4) {
                var image = mask(b.height(),pad);
                int cap = image.getWidth()/2-1;
                int left = b.left-pad, right = b.right+pad;
                strip(canvas,image,0,cap,left,left+cap,b.top-pad);
                strip(canvas,image,cap,cap+2,left+cap,right-cap,b.top-pad);
                strip(canvas,image,cap+2,image.getWidth(),right-cap,right,b.top-pad);
            }
            super.draw(canvas);
        }

        private void strip(Canvas canvas,Bitmap image,int x0,int x1,int left,int right,int top) {
            if (right<=left) return;
            source.set(x0,0,x1,image.getHeight());
            target.set(left,top,right,top+image.getHeight());
            canvas.drawBitmap(image,source,target,paint);
        }
    }

    public static GradientDrawable shape(Context context,int fill,boolean dark) {
        return new Face(context,fill,dark);
    }

    /** Allow overflow on the button row only. Keep media grids clipped to their own viewport. */
    public static void apply(View view,int fill,boolean dark,boolean ripple) {
        view.setBackground(shape(view.getContext(),fill,dark));
        view.setElevation(0);
        if (ripple) view.setForeground(new RippleDrawable(ColorStateList.valueOf(0x20808080),null,
                Controls.shape(Color.WHITE,32,view.getContext())));
    }
}
