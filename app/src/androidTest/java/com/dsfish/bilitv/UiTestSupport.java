package com.dsfish.bilitv;

import android.os.SystemClock;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;

import com.dsfish.bilitv.ui.MainActivity;

import java.util.concurrent.atomic.AtomicInteger;

/** UI 自动化测试的公共等待工具。 */
final class UiTestSupport {

    private UiTestSupport() {
    }

    /** 轮询当前活动里的卡片数量，直到 > 0 或超时；返回最后看到的数量。 */
    static int waitForCards(ActivityScenario<MainActivity> scenario, long timeoutMs) {
        final long deadline = SystemClock.uptimeMillis() + timeoutMs;
        final AtomicInteger count = new AtomicInteger();
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> {
                RecyclerView rv = activity.findViewById(R.id.recycler);
                if (rv != null && rv.getAdapter() != null) {
                    count.set(rv.getAdapter().getItemCount());
                }
            });
            if (count.get() > 0) return count.get();
            SystemClock.sleep(200);
        }
        return count.get();
    }

    /** 等主线程布局稳定（简单轮询，不依赖 Espresso IdlingResource）。 */
    static void sleep(long ms) {
        SystemClock.sleep(ms);
    }
}
