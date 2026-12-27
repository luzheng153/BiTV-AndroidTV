package com.dsfish.bilitv.util;

import android.content.Context;
import android.text.TextUtils;

import com.dsfish.bilitv.BuildConfig;

import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 本地诊断信息：缓存最近 5 条接口错误 + 最近一次播放错误和播放源，不记录 Cookie / 账号信息。
 * 设置页「缓存 / 关于」里展示，方便电视端不方便接 ADB 时排查问题。
 */
public final class Diag {

    private static final String K_API_ERR = "diag_last_api_error";
    private static final String K_API_AT = "diag_last_api_at";
    /** 最近几条接口错误，每行：毫秒时间戳 \t 文案（新的在前） */
    private static final String K_API_RECENT = "diag_recent_api_errors";
    private static final int MAX_API_ERRORS = 5;
    private static final String K_PLAY_ERR = "diag_last_play_error";
    private static final String K_PLAY_ERR_AT = "diag_last_play_at";
    private static final String K_PLAY_SRC = "diag_last_play_source";
    private static final String K_PLAY_SRC_AT = "diag_last_play_source_at";

    private Diag() {
    }

    public static void recordApiError(String where, Throwable e) {
        if (e == null || isCanceled(e)) return;
        String msg = e.getMessage();
        if (TextUtils.isEmpty(msg)) msg = e.getClass().getSimpleName();
        appendApiError((where == null ? "接口" : where) + "：" + msg);
    }

    /** 接口错误保留最近 5 条，避免后台预取 / 非当前页的报错把当前页真正的错误顶掉。 */
    private static void appendApiError(String value) {
        if (TextUtils.isEmpty(value)) return;
        long now = System.currentTimeMillis();
        String line = now + "\t" + clip(value, 160);
        String saved = Sp.get(K_API_RECENT, "");
        StringBuilder sb = new StringBuilder(line);
        int count = 1;
        if (!TextUtils.isEmpty(saved)) {
            for (String old : saved.split("\n")) {
                if (TextUtils.isEmpty(old) || count >= MAX_API_ERRORS) continue;
                sb.append('\n').append(old);
                count++;
            }
        }
        Sp.put(K_API_RECENT, sb.toString());
        Sp.put(K_API_ERR, clip(value, 260));
        Sp.putLong(K_API_AT, now);
    }

    /** 切 Tab / 离开页面主动取消的请求不是真的接口错误，别污染诊断记录。 */
    private static boolean isCanceled(Throwable e) {
        Throwable t = e;
        int guard = 0;
        while (t != null && guard++ < 6) {
            if (t instanceof java.io.InterruptedIOException
                    || t instanceof java.util.concurrent.CancellationException
                    || t instanceof InterruptedException) {
                return true;
            }
            String msg = t.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.US);
                if (lower.contains("canceled") || lower.contains("cancelled")
                        || lower.contains("interrupted")) {
                    return true;
                }
            }
            t = t.getCause();
        }
        return false;
    }

    /** 从完整 URL 提取可读接口路径，去掉 host 和 query，避免记录敏感参数 */
    public static String apiLabel(String url) {
        try {
            String path = new URL(url).getPath();
            return "接口 " + (TextUtils.isEmpty(path) ? url : path);
        } catch (Exception e) {
            return "接口";
        }
    }

    public static void recordPlaySource(String source) {
        if (TextUtils.isEmpty(source)) return;
        Sp.put(K_PLAY_SRC, clip(source, 260));
        Sp.putLong(K_PLAY_SRC_AT, System.currentTimeMillis());
    }

    public static void recordPlayError(String error) {
        record(K_PLAY_ERR, K_PLAY_ERR_AT, error);
    }

    private static void record(String msgKey, String timeKey, String value) {
        if (TextUtils.isEmpty(value)) return;
        Sp.put(msgKey, clip(value, 260));
        Sp.putLong(timeKey, System.currentTimeMillis());
    }

    public static String summary(Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("版本：BiTV v").append(BuildConfig.VERSION_NAME)
                .append("（versionCode ").append(BuildConfig.VERSION_CODE).append("）")
                .append(BuildConfig.PREFER_HEVC ? " · HEVC 构建" : " · AVC 构建");
        sb.append("\n最近播放源：").append(entry(K_PLAY_SRC, K_PLAY_SRC_AT));
        sb.append("\n最近播放错误：").append(entry(K_PLAY_ERR, K_PLAY_ERR_AT));
        sb.append("\n最近接口错误：\n").append(recentApiErrors());
        return sb.toString();
    }

    /**
     * 导出完整诊断报告到无需任何存储权限的 App 外部私有目录（/sdcard/Android/data/<pkg>/files/diag/）。
     * 在后台线程调用；返回生成的绝对路径。报告只含版本/机型/播放源/错误摘要/统计/最近日志，绝不包含 Cookie。
     */
    public static String exportReport(Context ctx) throws java.io.IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("BiTV 诊断报告\n生成时间：")
                .append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()))
                .append("\n设备：").append(android.os.Build.MODEL)
                .append(" (").append(android.os.Build.DEVICE).append(") Android ")
                .append(android.os.Build.VERSION.RELEASE)
                .append(" SDK ").append(android.os.Build.VERSION.SDK_INT)
                .append("\nJava 堆上限：").append(Runtime.getRuntime().maxMemory() / 1024 / 1024).append(" MB")
                .append("\n\n==== 基础诊断 ====\n").append(summary(ctx))
                .append("\n\n==== 播放统计 ====\n").append(PlaybackStats.summary())
                .append("\n\n==== 最近内存日志（最多 150 条 W/E） ====\n")
                .append(com.dsfish.bilitv.AppLog.recentLines())
                .append('\n');

        java.io.File dir = ctx.getApplicationContext().getExternalFilesDir("diag");
        if (dir == null) dir = new java.io.File(ctx.getApplicationContext().getFilesDir(), "diag");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new java.io.IOException("无法创建目录 " + dir);
        }
        String name = "BiTV-diag-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt";
        java.io.File file = new java.io.File(dir, name);
        java.io.FileOutputStream fos = null;
        java.io.OutputStreamWriter writer = null;
        try {
            fos = new java.io.FileOutputStream(file);
            writer = new java.io.OutputStreamWriter(fos, "UTF-8");
            writer.write(sb.toString());
            writer.flush();
        } finally {
            if (writer != null) try { writer.close(); } catch (Exception ignored) { }
            else if (fos != null) try { fos.close(); } catch (Exception ignored) { }
        }
        String path = file.getAbsolutePath();
        Sp.put("diag_last_export", path);
        return path;
    }

    /** 最近 5 条接口错误（时间倒序）；没有新格式记录时退回旧的单条字段。 */
    private static String recentApiErrors() {
        String saved = Sp.get(K_API_RECENT, "");
        if (TextUtils.isEmpty(saved)) return entry(K_API_ERR, K_API_AT);
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
        StringBuilder sb = new StringBuilder();
        for (String line : saved.split("\n")) {
            if (TextUtils.isEmpty(line)) continue;
            int tab = line.indexOf('\t');
            String at = "";
            String msg = line;
            if (tab > 0) {
                try {
                    at = fmt.format(new Date(Long.parseLong(line.substring(0, tab)))) + " · ";
                } catch (Exception ignored) {
                }
                msg = line.substring(tab + 1);
            }
            if (sb.length() > 0) sb.append('\n');
            sb.append(at).append(msg);
        }
        return sb.length() > 0 ? sb.toString() : "暂无记录";
    }

    private static String entry(String msgKey, String timeKey) {
        String msg = Sp.get(msgKey, "");
        if (TextUtils.isEmpty(msg)) return "暂无记录";
        long at = Sp.getLong(timeKey, 0);
        if (at <= 0) return msg;
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
        return fmt.format(new Date(at)) + " · " + msg;
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        String oneLine = s.replace('\n', ' ').replace('\r', ' ').trim();
        return oneLine.length() > max ? oneLine.substring(0, max) + "…" : oneLine;
    }
}