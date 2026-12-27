package com.dsfish.bilitv.util;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

/** 全局偏好：Cookie、buvid、wbi key 缓存 */
public class Sp {
    private static SharedPreferences sp;

    public static void init(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("bilitv", Context.MODE_PRIVATE);
    }

    public static String get(String k, String def) {
        return sp == null ? def : sp.getString(k, def);
    }

    public static void put(String k, String v) {
        if (sp != null) sp.edit().putString(k, v).apply();
    }

    /**
     * 同步落盘。只有「崩溃标记」这种断电/被杀也必须存下来的键才用它：
     * apply() 是异步写，进程被杀时可能还没写进去。
     */
    @SuppressLint("ApplySharedPref")
    public static void putSync(String k, String v) {
        if (sp != null) sp.edit().putString(k, v).commit();
    }

    /** 同步落盘（迁移标记这类「只该写一次」的键） */
    @SuppressLint("ApplySharedPref")
    public static void putSyncLong(String k, long v) {
        if (sp != null) sp.edit().putLong(k, v).commit();
    }

    /**
     * 崩溃标记专用后台同步写盘线程：保持 FIFO 顺序 commit 到闪存，
     * 既不丢「断电/被杀也尽量落盘」的语义，又不让 UI 线程在起播/退后台关键路径上阻塞。
     * LMK 对后台缓存进程是惰性回收的，onStop 后后台几毫秒内的 commit 有足够时间落盘。
     */
    private static final java.util.concurrent.ExecutorService SYNC_DISK_POOL =
            java.util.concurrent.Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "bilitv-sp-sync");
                    t.setDaemon(true);
                    return t;
                }
            });

    @SuppressLint("ApplySharedPref")
    public static void putSyncAsync(final String k, final String v) {
        if (sp == null) return;
        try {
            SYNC_DISK_POOL.execute(new Runnable() {
                @Override
                public void run() {
                    if (sp != null) sp.edit().putString(k, v).commit();
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }

    /** 读崩溃标记前调用：等已排队的后台同步写盘刷完（最多等 1.5 秒，避免冷启动卡死）。 */
    public static void awaitSyncWrites() {
        if (sp == null) return;
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        try {
            SYNC_DISK_POOL.execute(new Runnable() {
                @Override
                public void run() {
                    latch.countDown();
                }
            });
            latch.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        }
    }

    public static long getLong(String k, long def) {
        return sp == null ? def : sp.getLong(k, def);
    }

    public static void putLong(String k, long v) {
        if (sp != null) sp.edit().putLong(k, v).apply();
    }

    public static boolean getBool(String k, boolean def) {
        return sp == null ? def : sp.getBoolean(k, def);
    }

    public static void putBool(String k, boolean v) {
        if (sp != null) sp.edit().putBoolean(k, v).apply();
    }

    public static void clearLogin() {
        if (sp != null) {
            sp.edit().remove("cookie").remove("uid").remove("uname").remove("face").apply();
        }
    }

    /** 有效的 SESSDATA（非空且不是 deleted）才算已登录，避免过期 / 被服务端清空的 Cookie 误判。 */
    public static boolean isLogin() {
        return CookieHeader.hasValidSession(get("cookie", ""));
    }
}
