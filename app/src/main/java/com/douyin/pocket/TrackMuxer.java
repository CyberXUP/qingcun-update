package com.douyin.pocket;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Lossless MP4 remux using Android's codec APIs. Video/audio sources never hit an external server. */
final class TrackMuxer {
    interface Cancel {void check()throws IOException;}
    static void combine(List<File> inputs,File output,boolean consecutive,Cancel cancel)throws IOException {
        var readers=new ArrayList<MediaExtractor>();MediaMuxer mux=null;boolean started=false;
        try{
            for(File f:inputs){MediaExtractor r=new MediaExtractor();readers.add(r);r.setDataSource(f.getAbsolutePath());}
            if(readers.isEmpty())throw new IOException("没有可合并的音视频");
            mux=new MediaMuxer(output.getAbsolutePath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            var formats=new ArrayList<MediaFormat>();var destinations=new ArrayList<int[]>();
            for(int part=0;part<readers.size();part++){
                MediaExtractor reader=readers.get(part);int[] map=new int[reader.getTrackCount()];java.util.Arrays.fill(map,-1);
                for(int track=0;track<reader.getTrackCount();track++){
                    MediaFormat format=reader.getTrackFormat(track);String mime=format.getString(MediaFormat.KEY_MIME);
                    if(mime==null||!(mime.startsWith("video/")||mime.startsWith("audio/")))continue;
                    if(consecutive&&part>0){
                        for(int i=0;i<formats.size();i++)if(mime.equals(formats.get(i).getString(MediaFormat.KEY_MIME))){
                            MediaFormat original=formats.get(i);
                            for(String key:new String[]{MediaFormat.KEY_WIDTH,MediaFormat.KEY_HEIGHT,MediaFormat.KEY_SAMPLE_RATE,MediaFormat.KEY_CHANNEL_COUNT})
                                if(format.containsKey(key)&&original.containsKey(key)&&format.getInteger(key)!=original.getInteger(key))throw new IOException("分段视频参数不同，无法无损合并");
                            map[track]=i;break;
                        }
                        if(map[track]<0)throw new IOException("分段音视频轨道不一致");
                    }else{
                        int dest=mux.addTrack(format);map[track]=dest;formats.add(format);
                        if(mime.startsWith("video/")&&format.containsKey(MediaFormat.KEY_ROTATION))mux.setOrientationHint(format.getInteger(MediaFormat.KEY_ROTATION));
                    }
                }
                destinations.add(map);
            }
            if(formats.isEmpty())throw new IOException("无法读取视频轨道");
            mux.start();started=true;long offset=0;var buffer=ByteBuffer.allocateDirect(4*1024*1024);var info=new MediaCodec.BufferInfo();
            for(int part=0;part<readers.size();part++){
                MediaExtractor reader=readers.get(part);int[] map=destinations.get(part);long length=0,last=0;
                for(int t=0;t<map.length;t++)if(map[t]>=0){reader.selectTrack(t);var f=reader.getTrackFormat(t);if(f.containsKey(MediaFormat.KEY_DURATION))length=Math.max(length,f.getLong(MediaFormat.KEY_DURATION));}
                while(reader.getSampleTrackIndex()>=0){
                    cancel.check();long required=reader.getSampleSize();
                    if(required>64*1024*1024)throw new IOException("视频帧过大");
                    if(required>buffer.capacity())buffer=ByteBuffer.allocateDirect((int)required);
                    buffer.clear();int count=reader.readSampleData(buffer,0);if(count<0)break;
                    int track=reader.getSampleTrackIndex();long time=Math.max(0,reader.getSampleTime());last=Math.max(last,time);
                    info.set(0,count,time+(consecutive?offset:0),(reader.getSampleFlags()&MediaExtractor.SAMPLE_FLAG_SYNC)!=0?MediaCodec.BUFFER_FLAG_KEY_FRAME:0);
                    if(map[track]>=0)mux.writeSampleData(map[track],buffer,info);reader.advance();
                }
                offset+=Math.max(length,last+1);
            }
            mux.stop();started=false;
        }catch(RuntimeException e){throw new IOException("音视频合并失败："+e.getClass().getSimpleName(),e);}
        finally{if(mux!=null){if(started)try{mux.stop();}catch(Exception ignored){}mux.release();}for(var r:readers)r.release();}
    }
}
