package com.dsfish.bilitv.player;

import android.os.Handler;
import android.os.Looper;

import com.dsfish.bilitv.util.SleepTimerSettings;

/**
 * 播放页睡眠定时调度：每秒检查一次持久化截止时间。
 * 退到后台（onPause）停止本地 tick；回前台时若后台期间已到点则静默清除，绝不突然关掉用户后来打开的页面。
 * 只有当前 Activity 在前台且亲眼看到定时从有效走到到期时才触发退出播放。
 */
final class SleepTimerController {

    interface Host {
        boolean isAlive();

        boolean isForeground();

        void showHud(String text);

        void onSleepTimerExpired();
    }

    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean warned60 = false;
    private boolean warned10 = false;
    private boolean running = false;
    /** 当前 tick 对应的截止时间：检测用户在后台通过首页设置改过定时（换了截止时间则重置提醒标志） */
    private long scheduledDeadline = 0L;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running || !host.isAlive()) return;
            long now = System.currentTimeMillis();
            long d = SleepTimerSettings.deadlineMs();
            if (d <= 0) {
                running = false;
                return;
            }
            long rem = d - now;
            if (rem <= 0) {
                running = false;
                SleepTimerSettings.clear();
                if (host.isForeground()) {
                    com.dsfish.bilitv.AppLog.i("BiliTV", "sleep timer expired, exit player");
                    host.onSleepTimerExpired();
                }
                return;
            }
            int level = SleepTimerSettings.warningLevel(rem, warned60, warned10);
            if (level == 2) {
                warned10 = true;
                warned60 = true;
                host.showHud("睡眠定时：即将停止播放并退出");
            } else if (level == 1) {
                warned60 = true;
                host.showHud("睡眠定时：1 分钟后停止播放");
            }
            handler.postDelayed(this, Math.min(1000L, Math.max(200L, rem)));
        }
    };

    SleepTimerController(Host host) {
        this.host = host;
    }

    /** Activity onCreate 调用：消费首页预设档位开始倒计时；恢复未到期定时；进页面前已到期的旧残留静默清理。 */
    void start() {
        SleepTimerSettings.applyPendingOnPlayerStart(System.currentTimeMillis());
        long d = SleepTimerSettings.deadlineMs();
        if (d <= 0) return;
        if (SleepTimerSettings.isExpired(System.currentTimeMillis())) {
            SleepTimerSettings.clear();
            return;
        }
        scheduleTick();
    }

    /** 用户在设置面板确认选择某档位后调用（只在档位下标变化时调用，避免改画质时顺手重置倒计时）。 */
    void setMinutes(int minutes) {
        cancelTick();
        SleepTimerSettings.scheduleMinutes(minutes, System.currentTimeMillis());
        scheduledDeadline = SleepTimerSettings.deadlineMs();
        if (minutes <= 0) {
            host.showHud("已关闭睡眠定时");
            return;
        }
        warned60 = false;
        warned10 = false;
        running = true;
        host.showHud("睡眠定时 " + minutes + " 分钟（换集不重置）");
        handler.postDelayed(tick, 1000);
    }

    void onPause() {
        running = false;
        handler.removeCallbacks(tick);
    }

    void onResume() {
        // 兼容旧 PlayerActivity 压返回栈后从首页再按返回回来的场景：onResume 同样消费首页预设档位
        SleepTimerSettings.applyPendingOnPlayerStart(System.currentTimeMillis());
        handler.removeCallbacks(tick);
        long d = SleepTimerSettings.deadlineMs();
        long now = System.currentTimeMillis();
        if (d <= 0) {
            running = false;
            return;
        }
        // 后台期间已到点的（用户已离开播放）静默清掉；未到期则按持久化截止时间重新接管（含后台刚改的档位）
        if (now >= d) {
            running = false;
            SleepTimerSettings.clear();
            return;
        }
        if (d != scheduledDeadline) {
            warned60 = false;
            warned10 = false;
            scheduledDeadline = d;
        }
        running = true;
        handler.postDelayed(tick, 1000);
    }

    void destroy() {
        cancelTick();
    }

    private void scheduleTick() {
        warned60 = false;
        warned10 = false;
        running = true;
        scheduledDeadline = SleepTimerSettings.deadlineMs();
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, 1000);
    }

    private void cancelTick() {
        running = false;
        scheduledDeadline = 0L;
        handler.removeCallbacks(tick);
    }
}
