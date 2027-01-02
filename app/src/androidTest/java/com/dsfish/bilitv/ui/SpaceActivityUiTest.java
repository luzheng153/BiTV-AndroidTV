package com.dsfish.bilitv.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

import android.content.Intent;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.dsfish.bilitv.R;

import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * UP 主空间拆分回归：菜单容器不抢焦点、文案统一、左右键路由与拆分后协调正常。
 */
@RunWith(AndroidJUnit4.class)
public class SpaceActivityUiTest {

    @Test
    public void menuFocusRoutingAndUnifiedLiveBadgeTextStayIntact() {
        Intent intent = new Intent(ApplicationProvider.getApplicationContext(), SpaceActivity.class);
        intent.putExtra(SpaceActivity.EXTRA_MID, 486906719L);
        intent.putExtra(SpaceActivity.EXTRA_NAME, "索尼音乐中国");

        ActivityScenario<SpaceActivity> scenario = ActivityScenario.launch(intent);
        try {
            SystemClock.sleep(3000);
            scenario.onActivity(activity -> {
                assertFalse(activity.isFinishing());
                HorizontalScrollView scroll = activity.findViewById(R.id.submenu_scroll);
                assertFalse("菜单横向滚动容器不能抢焦点", scroll.isFocusable());
                assertFalse(scroll.isFocusableInTouchMode());

                TextView liveBadge = activity.findViewById(R.id.live_badge);
                assertEquals("直播中", String.valueOf(liveBadge.getText()));
                TextView tabVideos = activity.findViewById(R.id.tab_videos);
                assertEquals("全部视频投稿", String.valueOf(tabVideos.getText()));

                // 焦点先放在「全部视频投稿」上
                View currentFocusBefore = activity.getCurrentFocus();
                if (currentFocusBefore != null) currentFocusBefore.clearFocus();
                tabVideos.requestFocus();
            });
            SystemClock.sleep(300);

            // 模拟遥控器按右键：焦点只允许落在菜单标签上，不能落到容器自身或丢失
            scenario.onActivity(activity -> {
                activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT));
                activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT));
            });
            SystemClock.sleep(400);

            scenario.onActivity(activity -> {
                View focused = activity.getCurrentFocus();
                assertNotNull("按右键后焦点不能消失", focused);
                HorizontalScrollView scroll = activity.findViewById(R.id.submenu_scroll);
                assertFalse("焦点不能落到滚动容器本身", focused == scroll);
                LinearLayout container = activity.findViewById(R.id.submenu_container);
                if (container.getChildCount() == 1) {
                    assertEquals("无合集时按右键应留在「全部视频投稿」", R.id.tab_videos, focused.getId());
                } else {
                    assertEquals("有合集时按右键焦点应移动到容器内标签",
                            R.id.submenu_container, focused.getParent() instanceof View
                                    ? ((View) focused.getParent()).getId() : -1);
                }
            });
        } finally {
            scenario.close();
        }
    }
}
