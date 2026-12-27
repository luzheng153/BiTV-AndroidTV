package com.dsfish.bilitv.player;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import static org.junit.Assert.assertFalse;

/**
 * 回归测试：防止以后又把可被 UI 线程 applySettings 修改的共享文字 Paint 加回 DanmakuView。
 * 后台预渲染只使用 RenderSpec 不可变快照和 rasterize 内部新建的局部 Paint。
 */
public class DanmakuViewPaintRaceTest {

    @Test
    public void renderSpecFieldsAreFinalAndImmutableSnapshot() throws Exception {
        Field[] fields = DanmakuView.RenderSpec.class.getDeclaredFields();
        assertFalse(fields.length == 0);
        for (Field f : fields) {
            assertFalse(Modifier.isStatic(f.getModifiers()));
            org.junit.Assert.assertTrue(Modifier.isFinal(f.getModifiers()));
        }
    }

    @Test
    public void danmakuViewNoLongerSharesBackgroundPaintFields() throws Exception {
        for (String oldShared : new String[]{"bgFill", "bgStroke", "fillPaint", "strokePaint"}) {
            boolean found = false;
            for (Field f : DanmakuView.class.getDeclaredFields()) {
                if (f.getName().equals(oldShared)) found = true;
            }
            assertFalse("不应再保留共享文字画笔字段 " + oldShared, found);
        }
    }
}
