package com.dsfish.bilitv;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.junit.Assert.assertFalse;

import android.content.Intent;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.dsfish.bilitv.player.PlayerActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * 播放页启动冒烟测试：直接带 bvid 打开播放页，确认核心视图创建完成且 Activity 保持存活。
 * 不等待网络起播成功，避免受测试网络 / 视频状态影响；真正起播仍由手工真机验证覆盖。
 */
@RunWith(AndroidJUnit4.class)
public class PlayerUiSmokeTest {

    @Test
    public void playerActivityLaunchesWithoutFinishing() {
        Intent intent = new Intent(ApplicationProvider.getApplicationContext(), PlayerActivity.class);
        intent.putExtra("bvid", "BV1GJ411x7h7");
        intent.putExtra("title", "UI 自动化测试视频");

        ActivityScenario<PlayerActivity> scenario = ActivityScenario.launch(intent);
        try {
            onView(withId(R.id.player_view)).check(matches(isDisplayed()));
            onView(withId(R.id.danmaku_view)).check(matches(isDisplayed()));

            UiTestSupport.sleep(1500);
            scenario.onActivity(activity -> {
                assertFalse("播放页启动后不应自动 finish", activity.isFinishing());
                assertFalse("播放页启动后不应被销毁", activity.isDestroyed());
            });
        } finally {
            scenario.close();
        }
    }
}
