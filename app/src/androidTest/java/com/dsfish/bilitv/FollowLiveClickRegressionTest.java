package com.dsfish.bilitv;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.view.View;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;

import com.dsfish.bilitv.ui.MainActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * 回归：关注开播 Tab 点击直播卡片不能闪退回桌面。
 *
 * 背景：Android 5 上 NetworkMonitor 首次回调被误判成网络切换，进而在主线程
 * 关闭 OkHttp 空闲连接触发 NetworkOnMainThreadException，进程崩溃退回桌面。
 * 该用例在已登录且关注开播有直播数据的盒子上执行；无数据时跳过（Assume）。
 */
@RunWith(AndroidJUnit4.class)
public class FollowLiveClickRegressionTest {

    @Test
    public void clickingFollowLiveCardKeepsAppInForeground() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> activity.findViewById(R.id.tab_follow).performClick());

            int cards = UiTestSupport.waitForCards(scenario, 8000);
            assumeTrue("关注开播 Tab 当前没有直播卡片（可能未登录或无关注开播），跳过", cards > 0);

            scenario.onActivity(activity -> {
                RecyclerView rv = activity.findViewById(R.id.recycler);
                RecyclerView.ViewHolder vh = rv == null ? null : rv.findViewHolderForAdapterPosition(0);
                View card = vh != null ? vh.itemView : null;
                if (card == null) {
                    // 布局尚未完成时退回到 RecyclerView 第一行滚动后再点
                    if (rv != null) rv.scrollToPosition(0);
                    throw new AssertionError("关注开播列表第一张卡片未渲染");
                }
                card.performClick();
            });

            UiTestSupport.sleep(4000);

            UiDevice device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
            String pkg = device.getCurrentPackageName();
            assertTrue("点击关注开播直播卡片后应停留在 BiTV（当前包名=" + pkg + "）",
                    "com.dsfish.bilitv".equals(pkg));
            assertTrue("BiTV 窗口应仍在前台",
                    device.hasObject(By.pkg("com.dsfish.bilitv")));
        }
    }
}
