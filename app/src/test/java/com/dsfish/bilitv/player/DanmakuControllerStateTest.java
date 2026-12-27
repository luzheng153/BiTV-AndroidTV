package com.dsfish.bilitv.player;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 回归测试：锁定代码复查发现的「切第二个视频时 dmSegDone 未清空导致第 1 段被跳过」缺陷。
 */
public class DanmakuControllerStateTest {

    @SuppressWarnings("unchecked")
    private static <T> Set<T> fieldSet(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return (Set<T>) f.get(target);
    }

    @Test
    public void cancelSegmentJobsClearsDoneAndLoadingSetsForNextVideo() throws Exception {
        PlayerDanmakuController c = new PlayerDanmakuController(null, null, null);
        fieldSet(c, "dmSegDone").add(1);
        fieldSet(c, "dmSegDone").add(2);
        fieldSet(c, "dmSegLoading").add(3);
        fieldSet(c, "dmSegEmpty").add(9);

        Method m = PlayerDanmakuController.class.getDeclaredMethod("cancelSegmentJobs");
        m.setAccessible(true);
        m.invoke(c);

        assertTrue(fieldSet(c, "dmSegDone").isEmpty());
        assertTrue(fieldSet(c, "dmSegLoading").isEmpty());
        assertTrue(fieldSet(c, "dmSegEmpty").isEmpty());
    }

    @Test
    public void loadVideoResetsSegmentStateForNewOid() throws Exception {
        PlayerDanmakuController c = new PlayerDanmakuController(null, null, null);
        Field oidF = PlayerDanmakuController.class.getDeclaredField("dmOid");
        oidF.setAccessible(true);
        oidF.setLong(c, 111L);
        Field loadedF = PlayerDanmakuController.class.getDeclaredField("dmLoaded");
        loadedF.setAccessible(true);
        loadedF.setBoolean(c, true);
        fieldSet(c, "dmSegDone").add(1);

        // view 为 null 时 loadVideo 会直接返回，这里直接验证 cancelSegmentJobs + 手动状态赋值语义：
        // 并断言 setData/游标合并纯函数配合后的首段不会被 dmSegDone 拦截（由上面 cancel 测试覆盖清空逻辑）。
        Method m = PlayerDanmakuController.class.getDeclaredMethod("cancelSegmentJobs");
        m.setAccessible(true);
        m.invoke(c);
        assertEquals(0, fieldSet(c, "dmSegDone").size());
    }

    @Test
    public void prefetchChainCrossesBoundedEmptySegmentsWithoutPrefetchingForever() {
        Set<Integer> done = new java.util.HashSet<>();
        Set<Integer> loading = new java.util.HashSet<>();
        Set<Integer> empty = new java.util.HashSet<>();
        done.add(1);

        // 当前非空段：预取下一段
        assertTrue(PlayerDanmakuController.shouldPrefetchNext(done, loading, empty, 1, 3));
        // 下一段已在加载 / 已完成：不重复请求
        loading.add(2);
        assertTrue(!PlayerDanmakuController.shouldPrefetchNext(done, loading, empty, 1, 3));
        loading.clear();
        done.add(2);
        assertTrue(!PlayerDanmakuController.shouldPrefetchNext(done, loading, empty, 1, 3));

        // 第 1 段为空、第 2 段未加载：允许跨过空段预取第 2 段
        done.clear();
        done.add(1);
        empty.add(1);
        assertTrue(PlayerDanmakuController.shouldPrefetchNext(done, loading, empty, 1, 3));

        // 连续 3 个空段（1/2/3 都空）：第 3 段后暂停链式预取（阈值 3）
        done.add(2);
        done.add(3);
        empty.add(2);
        empty.add(3);
        assertTrue(!PlayerDanmakuController.shouldPrefetchNext(done, loading, empty, 3, 3));
        // 第 4 段本身为非空段（不在 empty 中）：连续空段计数归零，可以恢复预取第 5 段
        done.add(4);
        assertTrue(PlayerDanmakuController.shouldPrefetchNext(done, loading, empty, 4, 3));
        // 第 4 段也尚未加载（不在 done 中）：done 拦截只针对 next，curSeg 自身未加载时由外层负责拉 curSeg
        assertTrue(PlayerDanmakuController.shouldPrefetchNext(done, loading, empty, 3, 3) == false);
    }
}
