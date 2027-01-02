package com.dsfish.bilitv;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.containsString;

import androidx.test.ext.junit.rules.ActivityScenarioRule;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.dsfish.bilitv.ui.MainActivity;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * 首页顶栏与设置二级菜单的 UI 冒烟 / 导航回归测试。
 * 使用 Espresso 直接操作 Activity 视图，不依赖遥控器焦点位置，适合在盒子上重复执行。
 */
@RunWith(AndroidJUnit4.class)
public class MainUiSmokeTest {

    @Rule
    public ActivityScenarioRule<MainActivity> activityRule =
            new ActivityScenarioRule<>(MainActivity.class);

    @Test
    public void topBarShowsMainTabsAndSettingsEntry() {
        onView(withId(R.id.tab_bar)).check(matches(isDisplayed()));
        onView(withId(R.id.tab_rcmd)).check(matches(withText("推荐")));
        onView(withId(R.id.tab_dynamic)).check(matches(withText("动态")));
        onView(withId(R.id.tab_follow)).check(matches(withText("关注开播")));
        onView(withId(R.id.tab_live)).check(matches(withText("直播")));
        onView(withId(R.id.tab_hot)).check(matches(withText("热门")));
        onView(withId(R.id.settings_btn)).check(matches(isDisplayed()));
        onView(withId(R.id.user_area)).check(matches(isDisplayed()));
        onView(withId(android.R.id.content)).check(matches(isDisplayed()));
    }

    @Test
    public void settingsCategoryMenuOpensAndCloses() {
        onView(withId(R.id.settings_btn)).perform(click());

        onView(withText(containsString("播放与解码"))).check(matches(isDisplayed()));
        onView(withText(containsString("弹幕设置"))).check(matches(isDisplayed()));
        onView(withText(containsString("推荐与界面"))).check(matches(isDisplayed()));
        onView(withText(containsString("缓存与诊断"))).check(matches(isDisplayed()));

        pressBack();
        onView(withText(containsString("播放与解码"))).check(doesNotExist());
    }

    @Test
    public void settingsSubMenuOpensAndBackReturnsToCategoryMenu() {
        onView(withId(R.id.settings_btn)).perform(click());
        onView(withText(containsString("弹幕设置"))).perform(click());

        // 二级面板：应显示弹幕相关分组
        onView(withText(containsString("弹幕字号"))).check(matches(isDisplayed()));

        // 返回回到一级分类页，而不是直接消失
        pressBack();
        onView(withText(containsString("播放与解码"))).check(matches(isDisplayed()));
        onView(withText(containsString("弹幕设置"))).check(matches(isDisplayed()));

        // 再次返回关闭一级菜单
        pressBack();
        onView(withText(containsString("播放与解码"))).check(doesNotExist());
    }
}
