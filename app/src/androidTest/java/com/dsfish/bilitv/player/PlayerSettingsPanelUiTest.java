package com.dsfish.bilitv.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;

import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * 播放设置拆分回归：分类菜单 → 「清晰度与解码」子面板（新统一文案）→ 返回键回到分类菜单并恢复焦点。
 */
@RunWith(AndroidJUnit4.class)
public class PlayerSettingsPanelUiTest {

    @Test
    public void qualitySubPanelShowsUnifiedCodecTextAndBackRestoresCategoryFocus() {
        Intent intent = new Intent(ApplicationProvider.getApplicationContext(), PlayerActivity.class);
        intent.putExtra("bvid", "BV1GJ411x7h7");
        intent.putExtra("title", "播放设置回归测试");

        ActivityScenario<PlayerActivity> scenario = ActivityScenario.launch(intent);
        UiDevice device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        try {
            UiTestSupport.sleep(1200);
            scenario.onActivity(PlayerActivity::showSettingsDialog);
            UiTestSupport.sleep(800);

            UiObject2 qualityRow = device.findObject(By.textContains("清晰度与解码"));
            assertNotNull("分类菜单应显示「清晰度与解码」", qualityRow);
            assertNotNull(device.findObject(By.textContains("弹幕样式")));

            qualityRow.click();
            UiTestSupport.sleep(800);

            assertNotNull("应进入清晰度与解码子面板",
                    device.findObject(By.textContains("解码方式")));
            assertNotNull(device.findObject(By.textContains("HEVC / H.265（硬解）")));
            assertNotNull(device.findObject(By.textContains("AVC / H.264（硬解）")));
            assertNull("不再出现旧的首页优先字样",
                    device.findObject(By.textContains("HEVC / H.265 优先")));

            device.pressBack();
            UiTestSupport.sleep(800);

            assertNotNull("返回后应回到播放设置分类菜单",
                    device.findObject(By.textContains("弹幕显示")));
            scenario.onActivity(activity -> assertFalse(activity.isFinishing()));
            // AlertDialog 是独立 Window，要从当前活跃窗口（UiAutomator）读取焦点行
            UiObject2 focusedNode = device.findObject(By.focused(true));
            assertNotNull("返回分类菜单后焦点不应丢失", focusedNode);
            String text = focusedNode.getText() == null ? "" : focusedNode.getText();
            assertTrue("焦点应恢复回到刚才的「清晰度与解码」，实际：" + text,
                    text.contains("清晰度与解码"));
        } finally {
            scenario.close();
        }
    }

    /** 复用同模块 sleep 工具（本测试放在 player 包以直接调 showSettingsDialog） */
    private static final class UiTestSupport {
        static void sleep(long ms) {
            android.os.SystemClock.sleep(ms);
        }
    }
}
