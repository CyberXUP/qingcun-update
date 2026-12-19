package com.douyin.pocket;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.SparseArray;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** A single handset. Only the clipped screen moves, including when interrupted mid-tap. */
final class GuideIllustration extends View {
    private static final int[] LENGTH = {8800,9200,11800};
    private static final float[] STILL = {5.72f,6.75f,8.68f};
    private static final int WHITE = 0xffffffff, BLACK = 0xff161616;
    private final int ink, paper, soft, edge, muted, accent, contrast;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path(), screenMask = new Path();
    private final SparseArray<Drawable> glyphs = new SparseArray<>();
    private final Typeface medium = Typeface.create("sans-serif-medium",Typeface.NORMAL);
    private final ValueAnimator clock = ValueAnimator.ofFloat(0,1);
    private float position, time;
    private int scene = -1;
    private boolean held, visible;

    GuideIllustration(Context c) {
        super(c);
        ink = Ui.ink(c);
        paper = Ui.cardColor(c);
        muted = Ui.muted(c);
        soft = Ui.soft(c);
        edge = Ui.line(c);
        accent = Ui.accent(c);
        contrast = Ui.onAccent(accent);
        screenMask.addRoundRect(0,0,208,354,25,25,Path.Direction.CW);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setTextAlign(Paint.Align.CENTER);
        clock.setInterpolator(new LinearInterpolator());
        clock.setRepeatCount(2);
        clock.addUpdateListener(a -> {
            time = (float)a.getAnimatedValue();
            invalidate();
        });
    }

    void screen(float p) {
        if (position!=p) {
            position = p;
            invalidate();
        }
    }

    void hold() {
        held = true;
        if (clock.isStarted()) clock.pause();
    }

    void play(int index) {
        held = false;
        if (scene!=index) {
            clock.cancel();
            scene = index;
            time = 0;
            if (index<LENGTH.length) {
                clock.setDuration(LENGTH[index]);
                clock.setFloatValues(0,LENGTH[index]/1000f);
            }
        }
        resumeScene();
    }

    private void resumeScene() {
        if (!visible || held || scene<0 || scene>=LENGTH.length) return;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            time = STILL[scene];
            invalidate();
        } else if (clock.isPaused()) clock.resume();
        else if (!clock.isStarted()) clock.start();
    }

    @Override public void onVisibilityAggregated(boolean show) {
        super.onVisibilityAggregated(show);
        visible = show;
        if (show) resumeScene();
        else if (clock.isStarted()) clock.pause();
    }

    @Override protected void onDetachedFromWindow() {
        clock.cancel();
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float scale = Math.min(Math.min(getWidth()/254f,getHeight()/388f),
                getResources().getDisplayMetrics().density*1.17f);
        c.save();
        c.translate(getWidth()*.5f,getHeight()*.5f);
        c.scale(scale,scale);
        c.translate(-104,-177);
        // The bezel is drawn once, outside the screen's transform.
        for (int n=9;n>0;n--) box(c,-5-n,-1-n,213+n,363+n,30+n,0x03000000);
        box(c,-7,72,-4,99,1.4f,ink);
        box(c,-7,106,-4,133,1.4f,ink);
        box(c,212,94,215,138,1.4f,ink);
        box(c,-5,-5,213,359,30,ink);
        c.save();
        c.clipPath(screenMask);
        int first = (int)position;
        drawScreen(c,first);
        if (position>first) drawScreen(c,first+1);
        c.restore();
        box(c,84,6,124,14,5,BLACK);
        box(c,81,345,127,348,2,0x73888888);
        c.restore();
    }

    private void drawScreen(Canvas c,int page) {
        float dx = (page-position)*208;
        c.save();
        c.translate(dx,0);
        c.clipRect(0,0,208,354);
        c.drawColor(paper);
        if (page!=scene) home(c,0,0,0);
        else if (page==0) paste(c);
        else if (page==1) floating(c);
        else library(c);
        c.restore();
    }

    private float ease(float a,float b) {
        float p = Math.max(0,Math.min(1,(time-a)/(b-a)));
        return p*p*(3-2*p);
    }

    private float during(float in,float out) {
        return ease(in,in+.38f)-ease(out,out+.38f);
    }

    private void box(Canvas c,float l,float t,float r,float b,float radius,int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        c.drawRoundRect(l,t,r,b,radius,radius,paint);
    }

    private void dot(Canvas c,float x,float y,float r,int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        c.drawCircle(x,y,r,paint);
    }

    private void line(Canvas c,float l,float t,float r,float b,float width,int color) {
        paint.setStrokeWidth(width);
        paint.setColor(color);
        c.drawLine(l,t,r,b,paint);
    }

    private void text(Canvas c,String label,float x,float y,float size,int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        paint.setTypeface(size>=13 ? medium : Typeface.DEFAULT);
        paint.setTextSize(size);
        c.drawText(label,x,y-(paint.ascent()+paint.descent())*.5f,paint);
    }

    private void icon(Canvas c,int resource,float x,float y,float size,int color) {
        var d = glyphs.get(resource);
        if (d==null) {
            d = getContext().getDrawable(resource).mutate();
            d.setBounds(0,0,48,48);
            glyphs.put(resource,d);
        }
        d.setTint(color);
        c.save();
        c.translate(x-size/2,y-size/2);
        c.scale(size/48,size/48);
        d.draw(c);
        c.restore();
    }

    private void tap(Canvas c,float x,float y,float at) {
        float t = time-at;
        if (t<-.34f || t>.44f) return;
        float amount = ease(at-.34f,at-.05f)-ease(at+.06f,at+.44f);
        float release = ease(at,at+.44f);
        float radius = 14-5*ease(at-.2f,at)+12*release;
        dot(c,x,y,radius,(Math.round(62*amount)<<24));
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(WHITE);
        paint.setAlpha(Math.round(240*amount));
        paint.setStrokeWidth(1.65f);
        c.drawCircle(x,y,radius,paint);
        dot(c,x,y,3.2f,(Math.round(amount*255)<<24)|0xffffff);
    }

    private void tick(Canvas c,float x,float y,float size,int color) {
        line(c,x-size,y,x-size*.25f,y+size*.67f,size*.32f,color);
        line(c,x-size*.25f,y+size*.67f,x+size,y-size*.65f,size*.32f,color);
    }

    private void progress(Canvas c,float x,float y,float width,float amount) {
        box(c,x,y,x+width,y+4,2,edge);
        if (amount>0) box(c,x,y,x+Math.max(4,width*amount),y+4,2,accent);
    }

    private void home(Canvas c,float pasted,float result,float download) {
        c.drawColor(paper);
        icon(c,R.drawable.ic_menu,22,36,20,ink);
        icon(c,R.drawable.ic_settings,186,36,19,ink);
        if (result<1) {
            c.save();
            c.clipRect(0,60,208,275);
            c.translate(0,-result*175);
            text(c,"想下载什么内容？",104,138,17,ink);
            icon(c,R.drawable.ic_history,70,177,15,muted);
            text(c,"最近保存",114,177,12,muted);
            icon(c,R.drawable.ic_paste_link,70,204,15,muted);
            text(c,"粘贴分享链接",123,204,12,muted);
            c.restore();
        }
        if (result>0) {
            c.save();
            c.clipRect(0,60,208,280);
            c.translate(0,(1-result)*225);
            text(c,"下载任务",46,78,15,ink);
            box(c,10,98,198,194,20,soft);
            landscape(c,18,108,63,76,12,0);
            text(c,"山海之间",122,124,14,ink);
            if (download<=0) {
                text(c,"1080P ﹀",119,159,12,muted);
                dot(c,174,159,16,accent);
                icon(c,R.drawable.ic_download,174,159,19,contrast);
            } else {
                text(c,download>=1 ? "下载完成" : Math.round(100*download)+"%",124,149,12,muted);
                progress(c,94,168,88,download);
            }
            c.restore();
        }
        box(c,10,293,198,332,20,edge);
        box(c,11,294,197,331,19,paper);
        icon(c,R.drawable.ic_paste_link,29,312,18,ink);
        if (pasted==0) text(c,"粘贴分享链接",87,312,12,muted);
        else {
            c.save();
            c.clipRect(44,297,44+116*pasted,327);
            text(c,"v.douyin.com/…",90,312,12,ink);
            icon(c,R.drawable.ic_clear_link,149,312,14,muted);
            c.restore();
        }
        dot(c,178,312,15,accent);
        icon(c,R.drawable.ic_parse,178,312,18,contrast);
    }

    // One small landscape is reused for the source video, download card and saved thumbnails.
    private void landscape(Canvas c,float l,float t,float w,float h,float r,int variant) {
        c.save();
        path.rewind();
        path.addRoundRect(l,t,l+w,t+h,r,r,Path.Direction.CW);
        c.clipPath(path);
        c.translate(l,t);
        c.scale(w/208,h/354);
        c.drawColor(variant%2==0 ? 0xffdedede : 0xffbcbcbc);
        dot(c,variant%2==0 ? 66 : 139,73+variant%3*19,25,WHITE);
        paint.setStyle(Paint.Style.FILL);
        for(int i=0;i<3;i++) {
            float y = 163+i*52;
            float offset = (variant%3-1)*28;
            path.rewind();
            path.moveTo(-1,y);
            path.cubicTo(32,y-62+offset,52,y+20,96,y-10);
            path.cubicTo(151,y-70-offset,161,y-51,210,y-32);
            path.lineTo(210,355);
            path.lineTo(-1,355);
            path.close();
            paint.setColor(i==0 ? 0xffa2a2a2 : i==1 ? 0xff717171 : 0xff373737);
            c.drawPath(path,paint);
        }
        for (int i=0;i<3;i++) {
            float x = 96+i*17,y = 73-i*9;
            line(c,x,y,x+4,y+3,1.3f,BLACK);
            line(c,x+4,y+3,x+9,y-1,1.3f,BLACK);
        }
        c.restore();
    }

    private void feed(Canvas c,float shareAt,float copyAt) {
        landscape(c,0,0,208,354,0,0);
        icon(c,R.drawable.ic_douyin,24,35,18,BLACK);
        text(c,"抖音",53,35,13,BLACK);
        dot(c,179,176,13,0x55ffffff);
        icon(c,R.drawable.ic_account,179,176,18,WHITE);
        icon(c,R.drawable.ic_bookmark,179,213,21,WHITE);
        path.rewind();
        path.moveTo(167,256);
        path.quadTo(168,242,180,242);
        path.lineTo(180,236);
        path.lineTo(193,247);
        path.lineTo(180,258);
        path.lineTo(180,252);
        path.quadTo(173,251,167,256);
        paint.setColor(WHITE);
        paint.setStyle(Paint.Style.FILL);
        c.drawPath(path,paint);
        text(c,"分享",180,270,11,WHITE);
        text(c,"山海之间",47,299,14,WHITE);
        line(c,20,318,108,318,3,0x77ffffff);
        tap(c,179,248,shareAt);
        float sheet = during(shareAt+.04f,copyAt+.28f);
        if (sheet>0) {
            c.save();
            c.translate(0,121*(1-sheet));
            box(c,0,239,208,380,23,paper);
            box(c,89,246,119,249,2,edge);
            dot(c,47,284,19,ink);
            icon(c,R.drawable.ic_share_out,47,284,22,paper);
            text(c,"复制链接",47,319,12,ink);
            dot(c,110,284,19,soft);
            icon(c,R.drawable.ic_download,110,284,21,ink);
            text(c,"保存",110,319,12,muted);
            dot(c,167,284,19,soft);
            icon(c,R.drawable.ic_more,167,284,19,ink);
            text(c,"更多",167,319,12,muted);
            tap(c,47,284,copyAt);
            c.restore();
        }
        float toast = during(copyAt+.02f,copyAt+.86f);
        if (toast>0) {
            c.save();
            c.scale(toast,toast,104,155);
            box(c,50,138,158,172,17,0xee121212);
            tick(c,70,155,5,WHITE);
            text(c,"已复制链接",113,155,12,WHITE);
            c.restore();
        }
    }

    private void paste(Canvas c) {
        float social = during(.25f,3.12f);
        if (social<1) {
            c.save();
            c.translate(-social*208,0);
            home(c,during(4.13f,7.93f),during(5.16f,7.93f),ease(6.32f,7.49f));
            tap(c,29,312,4.06f);
            tap(c,178,312,5.04f);
            tap(c,174,159,6.25f);
            c.restore();
        }
        if (social>0) {
            c.save();
            c.translate(208*(1-social),0);
            c.clipRect(0,0,208,354);
            feed(c,1.14f,2.02f);
            c.restore();
        }
    }

    private void settings(Canvas c,boolean login,float state) {
        c.drawColor(paper);
        icon(c,R.drawable.ic_back,24,37,18,ink);
        text(c,login ? "平台登录" : "常规",104,37,14,ink);
        box(c,11,75,197,login ? 230 : 179,18,soft);
        if (login) {
            loginRow(c,101,R.drawable.ic_douyin,"抖音",state);
            loginRow(c,153,R.drawable.ic_bili,"B站",0);
            loginRow(c,205,R.drawable.ic_xhs,"小红书",0);
            line(c,20,179,188,179,1,edge);
        } else {
            text(c,"悬浮球",50,101,14,ink);
            toggle(c,164,101,state);
            text(c,"点击悬浮球自动下载",82,153,12,ink);
            toggle(c,164,153,1);
        }
        line(c,20,127,188,127,1,edge);
    }

    private void toggle(Canvas c,float x,float y,float amount) {
        box(c,x-20,y-12,x+20,y+12,12,amount>.5f ? accent : 0xffbbbbbb);
        dot(c,x-8+16*amount,y,9,amount>.5f ? contrast : WHITE);
    }

    private void loginRow(Canvas c,float y,int id,String name,float state) {
        icon(c,id,34,y,20,ink);
        text(c,name,77,y,14,ink);
        if(state<.5f) {
            box(c,133,y-13,184,y+13,14,paper);
            text(c,"登录",159,y,12,ink);
        } else {
            tick(c,134,y,4,muted);
            text(c,"已登录",163,y,12,muted);
        }
    }

    private void floating(Canvas c) {
        float panel = during(.17f,2.10f);
        float social = during(2.1f,8.32f);
        home(c,0,0,0);
        if (panel>0) {
            c.save();
            c.translate(208*(1-panel),0);
            c.clipRect(0,0,208,354);
            settings(c,false,ease(1,1.24f));
            tap(c,166,101,1);
            c.restore();
        }
        if (social>0) {
            c.save();
            c.translate(-208*(1-social),0);
            c.clipRect(0,0,208,354);
            feed(c,3.08f,4.09f);
            c.restore();
        }
        float enabled = during(1.24f,8.12f);
        if (enabled<=0) return;
        float open = during(5.87f,7.94f);
        float amount = ease(6.12f,7.48f);
        c.save();
        c.translate(42*(1-enabled),0);
        float x = 183-79*open;
        float w = 20+72*open;
        float h = 20+11*open;
        box(c,x-w,101-h,x+w,101+h,21,0xf5222222);
        icon(c,R.drawable.ic_download,x-66*open,101,22,WHITE);
        if (open>.72f) {
            c.save();
            c.clipRect(54,78,x+w-6,127);
            text(c,amount>=1 ? "下载完成" : "山海之间",92,93,13,WHITE);
            if (amount>=1) tick(c,172,93,5,WHITE);
            else text(c,Math.round(amount*100)+"%",163,93,11,WHITE);
            box(c,60,112,178,116,2,0x55888888);
            box(c,60,112,60+118*amount,116,2,WHITE);
            c.restore();
        }
        tap(c,183,101,5.84f);
        c.restore();
    }

    private void library(Canvas c) {
        home(c,0,0,0);
        tap(c,186,36,.41f);
        float settings = during(.44f,2.53f);
        if (settings>0) {
            c.save();
            c.translate(208*(1-settings),0);
            c.clipRect(0,0,208,354);
            settings(c,false,0);
            box(c,11,198,197,250,18,soft);
            text(c,"平台登录",54,224,14,ink);
            text(c,"›",174,223,21,muted);
            tap(c,120,224,1.00f);
            float login = ease(1.03f,1.37f);
            if (login>0) {
                c.save();
                c.translate(208*(1-login),0);
                c.clipRect(0,0,208,354);
                settings(c,true,ease(1.89f,2.14f));
                tap(c,156,101,1.80f);
                c.restore();
            }
            c.restore();
        }
        tap(c,22,36,3.13f);
        float drawer = during(3.19f,4.3f);
        if (drawer>0) {
            c.save();
            box(c,0,0,208,354,0,Math.round(68*drawer)<<24);
            c.translate(-165*(1-drawer),0);
            box(c,0,0,165,354,0,paper);
            text(c,"轻存",38,42,17,ink);
            icon(c,R.drawable.ic_close,140,42,17,ink);
            item(c,R.drawable.ic_download,"下载任务",16,88);
            item(c,R.drawable.ic_history,"最近保存",16,131);
            item(c,R.drawable.ic_bookmark,"收藏夹",16,174);
            item(c,R.drawable.ic_settings,"设置",16,308);
            tap(c,81,174,4.14f);
            c.restore();
        }
        float open = during(4.19f,10.98f);
        if (open>0) {
            c.save();
            c.translate(208*(1-open),0);
            c.clipRect(0,0,208,354);
            c.drawColor(paper);
            favorites(c);
            c.restore();
        }
    }

    private void item(Canvas c,int id,String title,float x,float y) {
        icon(c,id,x+12,y,18,ink);
        text(c,title,x+34+title.length()*6.5f,y,13,ink);
    }

    private void favorites(Canvas c) {
        float selection = during(6.18f,9.31f);
        int count = time<6.95f ? 0 : time<7.48f ? 1 : time<8.04f ? 2 : 3;
        if (selection<.5f) icon(c,R.drawable.ic_back,22,36,17,ink);
        text(c,selection<.5f ? "收藏夹" : count==0 ? "选择视频" :
                "已选择 "+count+" 项",104,36,14,ink);
        icon(c,selection<.5f ? R.drawable.ic_more : R.drawable.ic_close,184,36,18,ink);
        box(c,8,56,58,82,13,soft);
        text(c,"抖音",33,69,12,ink);
        text(c,"B站",82,69,12,muted);
        text(c,"全部收藏",164,69,11,muted);
        for (int i=0;i<6;i++) {
            float x = 8+65*(i%3), y = 93+92*(i/3);
            float at = switch(i) {case 0 -> 6.95f; case 1 -> 7.48f; case 4 -> 8.04f; default -> 0;};
            float chosen = at==0 ? 0 : ease(at,at+.18f);
            float inset = 3*chosen*selection;
            landscape(c,x+inset,y+inset,61-2*inset,88-2*inset,9,i);
            icon(c,R.drawable.ic_play_file,x+11,y+75,15,WHITE);
            if (selection>0) {
                dot(c,x+49,y+13,9*selection,WHITE);
                dot(c,x+49,y+13,7.6f*selection,chosen>0 ? accent : 0xff999999);
                if (chosen>0) tick(c,x+49,y+13,4.4f*chosen*selection,contrast);
            }
            if (at==0) continue;
            tap(c,x+32,y+44,at);
            if (time>9.5f) {
                float done = ease(9.5f,10.11f+i*.095f);
                box(c,x+4,y+5,x+29,y+24,10,0xe6222222);
                if (done>=1) tick(c,x+16,y+14,5,WHITE);
                else line(c,x+8,y+14,x+8+16*done,y+14,3,WHITE);
            }
        }
        if (selection>0) {
            c.save();
            c.translate(0,60*(1-selection));
            icon(c,R.drawable.ic_select_all,30,309,22,ink);
            box(c,106,292,196,326,17,count>0 ? accent : soft);
            int color = count>0 ? contrast : muted;
            icon(c,R.drawable.ic_download,130,309,17,color);
            text(c,"下载",164,309,14,color);
            tap(c,154,309,9.16f);
            c.restore();
        }
        tap(c,184,36,5.12f);
        float menu = during(5.18f,6.15f);
        if (menu>0) {
            c.save();
            c.scale(menu,menu,192,51);
            box(c,77,53,199,176,19,0x24000000);
            box(c,79,51,197,172,18,paper);
            item(c,R.drawable.ic_refresh,"刷新",94,73);
            item(c,R.drawable.ic_filter,"筛选",94,111);
            item(c,R.drawable.ic_select,"选择",94,149);
            tap(c,139,149,6.08f);
            c.restore();
        }
    }
}
