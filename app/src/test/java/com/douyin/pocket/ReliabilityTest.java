package com.douyin.pocket;

import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ReliabilityTest {
    static final String A = "https://v1.douyinvod.com/track";
    static final String B = "https://v2.douyinvod.com/track";

    @Test public void transientFailureUsesOtherRouteThenTwoBoundedRetries() throws Exception {
        var requests = new ArrayList<String>();
        var delays = new ArrayList<Integer>();
        MediaMirrors.download(List.of(A,A,B),"douyin",false,() -> {},(n,c) -> delays.add(n),url -> {
            requests.add(url);
            if (requests.size()==1) throw new SocketTimeoutException();
            if (requests.size()==2) throw new FailureKind.Http(503);
            if (requests.size()==3) throw new UnknownHostException();
        });
        assertEquals(List.of(A,B,A,B),requests);
        assertEquals(List.of(1,2),delays);
        requests.clear();
        assertThrows(SocketTimeoutException.class,() -> MediaMirrors.download(List.of(A),"douyin",false,
                () -> {},url -> {requests.add(url); throw new SocketTimeoutException();}));
        assertEquals(3,requests.size());
    }

    @Test public void permanentFailuresDoNotLoopAndInvalidMediaCanSwitch() throws Exception {
        for (IOException failure : List.of(new InterruptedIOException(),new MediaMirrors.RateLimited(),
                new IOException("ENOSPC"),new javax.net.ssl.SSLException("bad certificate"))) {
            var requests = new ArrayList<String>();
            assertThrows(IOException.class,() -> MediaMirrors.download(List.of(A,B),"douyin",false,
                    () -> {},url -> {requests.add(url);throw failure;}));
            assertEquals(List.of(A),requests);
        }
        var requests = new ArrayList<String>();
        MediaMirrors.download(List.of(A,B),"douyin",false,() -> {},url -> {
            requests.add(url);
            if (url.equals(A)) throw new FailureKind.Problem(FailureKind.INVALID,"bad movie");
        });
        assertEquals(List.of(A,B),requests);
    }

    @Test public void parserRetriesOnlyTransientAndCurrentRead() throws Exception {
        AtomicInteger count = new AtomicInteger();
        assertEquals("done",PlatformResolver.retryRead(() -> {
            if (count.incrementAndGet()==1) throw new ConnectException();
            return "done";
        },() -> true));
        assertEquals(2,count.get());
        count.set(0);
        assertThrows(InterruptedIOException.class,() -> PlatformResolver.retryRead(() -> {
            count.incrementAndGet(); throw new SocketTimeoutException();
        },() -> count.get()==0));
        assertEquals(1,count.get());
        assertThrows(FailureKind.Http.class,() -> PlatformResolver.retryRead(() -> {
            count.incrementAndGet(); throw new FailureKind.Http(403);
        },() -> true));
        assertEquals(2,count.get());
    }

    private static final class Reply extends HttpURLConnection {
        final Map<String,String> headers = new HashMap<>();
        final byte[] body;
        boolean broken;
        final long length;
        Reply(int code,String body,int length,String range) throws Exception {
            super(URI.create(A).toURL());
            responseCode=code;this.body=body.getBytes(java.nio.charset.StandardCharsets.UTF_8);this.length=length;
            headers.put("ETag","\"one\"");
            if (range != null) headers.put("Content-Range",range);
        }
        @Override public void disconnect() {}
        @Override public void connect() {}
        @Override public boolean usingProxy() {return false;}
        @Override public int getResponseCode(){return responseCode;}
        @Override public String getHeaderField(String name){return headers.get(name);}
        @Override public long getContentLengthLong(){return length;}
        @Override public InputStream getInputStream(){
            if (!broken) return new ByteArrayInputStream(body);
            return new FilterInputStream(new ByteArrayInputStream(body)) {
                @Override public int read(byte[] bytes,int offset,int count) throws IOException {
                    int n = super.read(bytes,offset,count);
                    if (n < 0) throw new IOException("unexpected end of stream");
                    return n;
                }
            };
        }
    }

    private String run(Reply... responses) throws Exception {
        var replies = new ArrayDeque<>(List.of(responses));
        var stream = new MediaStream(false,() -> false,() -> {},(a,b,c,d) -> {},uri -> replies.remove());
        var state = new MediaStream.Partial();
        var file = Files.createTempFile("download-test",".tmp");
        try {
            var item = new MediaInfo("demo","demo","",List.of(),0);
            MediaMirrors.download(List.of(A),"douyin",false,() -> {},url ->
                    stream.stream(url,file.toFile(),item,"",0,90,state));
            assertTrue(replies.isEmpty());
            return Files.readString(file);
        } finally { Files.deleteIfExists(file); }
    }

    @Test public void plainStreamFailureCanResume() throws Exception {
        var broken = new Reply(200,"abc",6,null);
        broken.broken = true;
        assertEquals("abcdef",run(broken,new Reply(206,"def",3,"bytes 3-5/6")));
    }

    @Test public void shortReadResumesWithMatchingRange() throws Exception {
        var resume = new Reply(206,"def",3,"bytes 3-5/6");
        assertEquals("abcdef",run(new Reply(200,"abc",6,null),resume));
        assertEquals("bytes=3-",resume.getRequestProperty("Range"));
        assertEquals("\"one\"",resume.getRequestProperty("If-Range"));
    }

    @Test public void badRangeCannotSpliceDifferentFiles() throws Exception {
        var changed = new Reply(206,"XYZ",3,"bytes 3-5/6");
        changed.headers.put("ETag","\"two\"");
        var absent = new Reply(206,"XYZ",3,"bytes 3-5/6");
        absent.headers.clear();
        for (Reply bad : List.of(new Reply(416,"",0,null),changed,absent,
                new Reply(206,"XYZ",3,"bytes 0-2/3"),new Reply(206,"XYZ",3,"bytes 3-5/8"))) {
            var full = new Reply(200,"UVWXYZ",6,null);
            assertEquals("UVWXYZ",run(new Reply(200,"abc",6,null),bad,full));
            assertNull(full.getRequestProperty("Range"));
        }
    }

    @Test public void missingValidatorOrRangeIgnoredRestartsEntireFile() throws Exception {
        var first = new Reply(200,"abc",6,null);
        first.headers.clear();
        var full = new Reply(200,"xyz",3,null);
        assertEquals("xyz",run(first,full));
        assertNull(full.getRequestProperty("Range"));
        assertEquals("xyz",run(new Reply(200,"abc",6,null),new Reply(200,"xyz",3,null)));
    }

    @Test public void statusTakesPrecedenceOverHtmlErrorBody() throws Exception {
        var gateway = new Reply(503,"",0,null);
        gateway.headers.put("content-type","text/html");
        assertEquals("OK",run(gateway,new Reply(200,"OK",2,null)));
        assertThrows(MediaMirrors.RateLimited.class,() -> run(new Reply(429,"",0,null)));
    }

    @Test public void reportIsBoundedWhitelistedAndExcludesCancellations() {
        String raw="";
        var e = new Diagnostics.Event(Diagnostics.Platform.XHS,Diagnostics.Stage.DOWNLOAD,
                Diagnostics.Result.OK,null,1,0);
        for(int i=0;i<140;i++) raw=Diagnostics.append(raw,e);
        assertEquals(120,raw.lines().count());
        String report=Diagnostics.report("https://example.com/?token=secret\n"
                +"XHS DOWNLOAD OK - 1 secret\n"+e.line()+"\nBILI DOWNLOAD CANCELLED CANCELLED 0 0\n"
                +"DOUYIN PARSE FAILED TIMEOUT 0 0\nBILI DOWNLOAD FAILED STORAGE 0 0\n");
        assertTrue(report.contains("50.0%"));
        assertFalse(report.contains("secret"));
        assertFalse(report.contains("https"));
        assertEquals(Diagnostics.Platform.OTHER,Diagnostics.platform("user-id"));
    }

    @Test public void formatsKeepPlatformAndMediaIdentity() {
        for (String url : List.of("https://v.douyin.com/Test0199A_b/","https://v.douyin.com/Test0267XyZ/",
                "https://b23.tv/Example","https://xhslink.com/a/Sample","https://xhslink.cn/a/Sample"))
            assertEquals(url,ShareLink.extract("分享 "+url+" 复制打开").url());
        assertEquals("douyin:7123456789012345678",ShareLink.extract("https://www.douyin.com/slides/7123456789012345678").workKey());
        assertEquals("bili:BV1Jny8zjEsd:p4",ShareLink.extract("https://m.bilibili.com/video/BV1Jny8zjEsd?p=4").workKey());
        assertEquals("xhs:0123456789abcdef01234567",ShareLink.extract("https://www.xiaohongshu.com/discovery/item/0123456789abcdef01234567").workKey());
    }
}
