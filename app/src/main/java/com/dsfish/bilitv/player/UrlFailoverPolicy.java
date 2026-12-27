package com.dsfish.bilitv.player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 备用地址轮换策略（纯 Java，无 Android 依赖，便于单元测试）。
 *
 * 约定：
 * - 一个 {@link FallbackDataSourceFactory} 实例对应一份候选列表，多个 DataSource 共享 sharedPreferred；
 * - 单次新起播优先从 MediaItem 指定的地址（requestedUrl）开始，而不是盲目从 urls[0] 开始——
 *   否则「换源重试」指定的候选地址会被覆盖回主地址；
 * - 某条候选打开失败 / 读流失败后，下次从它的下一条开始，避免连续重试同一个坏节点。
 */
final class UrlFailoverPolicy {

    private final List<String> urls;
    private final AtomicInteger sharedPreferred;
    private int currentIndex = -1;
    private int nextStart = -1;

    UrlFailoverPolicy(List<String> urls, AtomicInteger sharedPreferred) {
        List<String> copy = new ArrayList<>();
        if (urls != null) {
            for (String u : urls) {
                if (u != null && !u.isEmpty() && !copy.contains(u)) copy.add(u);
            }
        }
        this.urls = Collections.unmodifiableList(copy);
        this.sharedPreferred = sharedPreferred != null ? sharedPreferred : new AtomicInteger(0);
    }

    int size() {
        return urls.size();
    }

    String urlAt(int index) {
        return urls.get(index);
    }

    /** 按候选优先级给出本次 open 要尝试的下标顺序。 */
    synchronized List<Integer> candidatesForOpen(String requestedUrl) {
        int start;
        if (nextStart >= 0) {
            start = wrap(nextStart);
        } else {
            int byUri = requestedUrl == null ? -1 : urls.indexOf(requestedUrl);
            start = byUri >= 0 ? byUri : wrap(sharedPreferred.get());
        }
        return orderedFrom(start);
    }

    /** 记录第 index 条地址打开成功。 */
    synchronized void markOpened(int index) {
        currentIndex = index;
        nextStart = -1;
        sharedPreferred.set(index);
    }

    /** 记录第 index 条地址打开/读取失败：下次从它的下一条候选开始。 */
    synchronized void markFailed(int index) {
        if (urls.isEmpty()) return;
        nextStart = wrap(index + 1);
        sharedPreferred.set(nextStart);
    }

    synchronized int currentIndex() {
        return currentIndex;
    }

    private List<Integer> orderedFrom(int start) {
        List<Integer> out = new ArrayList<>(urls.size());
        for (int i = 0; i < urls.size(); i++) out.add(wrap(start + i));
        return out;
    }

    private int wrap(int index) {
        int n = urls.size();
        if (n == 0) return 0;
        int r = index % n;
        return r < 0 ? r + n : r;
    }
}
