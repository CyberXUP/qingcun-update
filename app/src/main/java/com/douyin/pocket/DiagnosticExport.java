package com.douyin.pocket;

import android.app.Activity;
import android.content.Intent;
import android.widget.Toast;
import java.nio.charset.StandardCharsets;

final class DiagnosticExport {
    private static final int CREATE = 45;
    private final Activity host;
    private final PocketApp app;
    private Confirmation dialog;

    DiagnosticExport(Activity host) {
        this.host = host;
        app = PocketApp.of(host);
    }

    void open() {
        if (dialog != null) return;
        dialog = new Confirmation(host,"下载诊断",Diagnostics.snapshot(app).split("\n",4)[1]
                + "。\n\n仅在本机保留最近 120 条记录。日志包含版本、平台、运行结果和重试等信息，不含作品、链接或账号。");
        dialog.setOnDismissListener(d -> dialog = null);
        dialog.action("导出诊断日志",Ui.Tone.PRIMARY,this::chooseFile);
        dialog.action("清除诊断日志",Ui.Tone.NEUTRAL,() -> {
            Diagnostics.clear(app);
            toast("诊断日志已清除");
        });
        dialog.cancelButton();
        dialog.show();
    }

    void close() { if (dialog != null) dialog.dismiss(); }

    private void chooseFile() {
        try {
            host.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/plain").putExtra(Intent.EXTRA_TITLE,"轻存下载诊断.txt"),CREATE);
        } catch (android.content.ActivityNotFoundException | SecurityException e) { toast("系统文件管理器不可用"); }
    }

    boolean result(int request,int result,Intent data) {
        if (request != CREATE) return false;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        var uri = data.getData();
        if (!"content".equals(uri.getScheme())) { toast("请选择可写入的文件"); return true; }
        String report = Diagnostics.snapshot(app);
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try (var out = app.getContentResolver().openOutputStream(uri,"wt")) {
                if (out == null) throw new java.io.IOException();
                out.write(report.getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                app.main.post(() -> toast("导出失败，请重新选择保存位置"));
                return;
            }
            app.main.post(() -> toast("诊断日志已导出"));
        });
        return true;
    }

    private void toast(String text) { Toast.makeText(app,text,Toast.LENGTH_SHORT).show(); }
}
