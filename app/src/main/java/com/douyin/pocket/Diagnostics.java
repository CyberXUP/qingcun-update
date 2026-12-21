package com.douyin.pocket;

import java.util.ArrayDeque;
import java.util.Locale;

/** Main-thread writes only. Never persist raw exceptions, URLs, identifiers or user content. */
final class Diagnostics {
    static final int LIMIT = 120;
    private static final String KEY = "download_diagnostics_v1";
    enum Stage { PARSE, DOWNLOAD }
    enum Result { OK, FAILED, CANCELLED }
    enum Platform { DOUYIN, BILI, XHS, OTHER }

    record Event(Platform platform, Stage stage, Result result, FailureKind reason, int retries, int switches) {
        String line() {
            return platform + " " + stage + " " + result + " " + (reason == null ? "-" : reason)
                    + " " + Math.max(0,retries) + " " + Math.max(0,switches);
        }

        static Event read(String input) {
            String[] fields = input.split(" ");
            if (fields.length != 6) return null;
            try {
                return new Event(Platform.valueOf(fields[0]),Stage.valueOf(fields[1]),Result.valueOf(fields[2]),
                        fields[3].equals("-") ? null : FailureKind.valueOf(fields[3]),
                        Integer.parseInt(fields[4]),Integer.parseInt(fields[5]));
            } catch (IllegalArgumentException e) { return null; }
        }
    }

    static Platform platform(String value) {
        return switch (value) {
            case "douyin" -> Platform.DOUYIN;
            case "bili" -> Platform.BILI;
            case "xhs" -> Platform.XHS;
            default -> Platform.OTHER;
        };
    }

    static void parseFailure(PocketApp app,ShareLink link,String message) {
        if (link != null) add(app,new Event(platform(link.platform()),Stage.PARSE,Result.FAILED,
                FailureKind.message(message),0,0));
    }

    static void transfer(PocketApp app,String platform,boolean ok,boolean cancelled,FailureKind reason,
                         int retries,int switches) {
        Result result = ok ? Result.OK : cancelled ? Result.CANCELLED : Result.FAILED;
        add(app,new Event(platform(platform),Stage.DOWNLOAD,result,
                ok ? null : cancelled ? FailureKind.CANCELLED : reason,retries,switches));
    }

    private static void add(PocketApp app,Event event) {
        var prefs = app.prefs();
        prefs.edit().putString(KEY,append(prefs.getString(KEY,""),event)).apply();
    }

    static String append(String previous, Event event) {
        String data = previous + event.line() + "\n";
        int start = data.length()-1;
        for (int i=0; i<LIMIT && start>=0; i++) start = data.lastIndexOf('\n',start-1);
        return data.substring(start+1);
    }

    static String report(String data) {
        var events = new ArrayDeque<Event>();
        for (String line : data.split("\n")) {
            var event = Event.read(line);
            if (event == null) continue;
            if (events.size() >= LIMIT) events.removeFirst();
            events.add(event);
        }
        int total=0, saved=0, recovered=0, parseFailures=0;
        var lines = new StringBuilder();
        for (var e : events) {
            if (e.stage() == Stage.PARSE) parseFailures++;
            else if (e.result() != Result.CANCELLED) {
                total++;
                if (e.result() == Result.OK) {
                    saved++;
                    if (e.switches()+e.retries()>0) recovered++;
                }
            }
            lines.append(e.line()).append('\n');
        }
        String rate = total == 0 ? "暂无样本" : String.format(Locale.ROOT,"%.1f%%",saved*100d/total);
        String summary = total == 0 ? "暂无已完成的下载样本" :
                "下载成功率 " + rate + "（" + saved + "/" + total + "，不计取消和解析失败）";
        return summary + "\n最近 " + events.size() + " 条记录，重试或换线后成功 " + recovered + " 次，解析失败 " + parseFailures
                + " 次\n\n平台 阶段 结果 原因 重试次数 换线次数\n" + lines;
    }

    static String snapshot(PocketApp app) {
        long version = 0;
        try { version = app.getPackageManager().getPackageInfo(app.getPackageName(),0).getLongVersionCode(); }
        catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        return "轻存 build " + version + " · Android API " + android.os.Build.VERSION.SDK_INT + "\n"
                + report(app.prefs().getString(KEY,""));
    }

    static void clear(PocketApp app) { app.prefs().edit().remove(KEY).apply(); }
}
