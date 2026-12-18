package com.douyin.pocket;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/** Checks container boundaries and both tracks, without loading the video into RAM. */
final class Mp4Check {
    static void validate(File file) throws IOException {
        validate(file,true);
    }
    static void validate(File file,boolean requireAudio) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(file, "r")) {
            Set<String> tracks = new HashSet<>();
            Set<String> boxes = new HashSet<>();
            scan(r, 0, r.length(), 0, tracks, boxes);
            if (!boxes.contains("ftyp") || !boxes.contains("mdat") || !boxes.contains("moov") || !tracks.contains("vide") || requireAudio&&!tracks.contains("soun"))
                throw new IOException(requireAudio?"未取得完整 MP4 音视频，未保存到相册":"动态照片 MP4 不完整，未保存到相册");
        }
    }
    private static void scan(RandomAccessFile r, long start, long end, int depth, Set<String> tracks, Set<String> boxes) throws IOException {
        if (depth > 4) throw new IOException("MP4 容器嵌套异常");
        long pos = start;
        while (pos + 8 <= end) {
            r.seek(pos);
            long size = Integer.toUnsignedLong(r.readInt());
            byte[] type = new byte[4]; r.readFully(type);
            String kind = new String(type, StandardCharsets.US_ASCII);
            int header = 8;
            if (size == 1) { if (pos + 16 > end) throw new IOException("MP4 头不完整"); size = r.readLong(); header = 16; }
            else if (size == 0) size = end - pos;
            if (size < header || size > end - pos) throw new IOException("视频文件不完整");
            boxes.add(kind);
            if (kind.equals("moov") || kind.equals("trak") || kind.equals("mdia")) scan(r, pos + header, pos + size, depth + 1, tracks, boxes);
            else if (kind.equals("hdlr") && size >= header + 12) { r.seek(pos + header + 8); r.readFully(type); tracks.add(new String(type, StandardCharsets.US_ASCII)); }
            pos += size;
        }
        if (pos != end) throw new IOException("视频尾部不完整");
    }
}
