package com.dsfish.bilitv;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * 统一日志门面：Debug 构建输出全部级别到 logcat；Release 构建输出 warn/error 到 logcat。
 *
 * 同时维护一个最多 150 行的内存环形缓冲（不落盘、不跨进程），供「诊断报告导出」附带最近日志上下文。
 * Release 下 R8 会裁掉 i/d/v 的 logcat 调用（整行调用被 assumenosideeffects 移除），因此 Release 环形缓冲主要收录 w/e。
 */
public final class AppLog {

    private static final int RING_MAX = 150;
    private static final ArrayDeque<String> RING = new ArrayDeque<>();
    private static final Object RING_LOCK = new Object();

    private AppLog() {
    }

    public static int v(String tag, String msg) {
        if (BuildConfig.DEBUG) append('V', tag, msg);
        return BuildConfig.DEBUG ? Log.v(tag, msg) : 0;
    }

    public static int d(String tag, String msg) {
        if (BuildConfig.DEBUG) append('D', tag, msg);
        return BuildConfig.DEBUG ? Log.d(tag, msg) : 0;
    }

    public static int i(String tag, String msg) {
        if (BuildConfig.DEBUG) append('I', tag, msg);
        return BuildConfig.DEBUG ? Log.i(tag, msg) : 0;
    }

    public static int w(String tag, String msg) {
        append('W', tag, msg);
        return Log.w(tag, msg);
    }

    public static int w(String tag, String msg, Throwable tr) {
        append('W', tag, msg + " (" + safeMsg(tr) + ")");
        return Log.w(tag, msg, tr);
    }

    public static int e(String tag, String msg) {
        append('E', tag, msg);
        return Log.e(tag, msg);
    }

    public static int e(String tag, String msg, Throwable tr) {
        append('E', tag, msg + " (" + safeMsg(tr) + ")");
        return Log.e(tag, msg, tr);
    }

    private static String safeMsg(Throwable tr) {
        return tr == null ? "" : String.valueOf(tr.getMessage());
    }

    private static void append(char level, String tag, String msg) {
        if (msg == null) return;
        String line;
        String oneLine = msg.replace('\n', ' ').replace('\r', ' ');
        if (oneLine.length() > 300) oneLine = oneLine.substring(0, 300) + "…";
        synchronized (RING_LOCK) {
            line = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + " " + level + "/" + tag + ": " + oneLine;
            RING.offerLast(line);
            while (RING.size() > RING_MAX) RING.pollFirst();
        }
    }

    /** 导出诊断报告用：读取最近内存日志快照（不含 Cookie）。 */
    public static String recentLines() {
        synchronized (RING_LOCK) {
            if (RING.isEmpty()) return "（本次进程暂无 W/E 日志记录）";
            StringBuilder sb = new StringBuilder();
            for (String s : RING) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(s);
            }
            return sb.toString();
        }
    }
}
