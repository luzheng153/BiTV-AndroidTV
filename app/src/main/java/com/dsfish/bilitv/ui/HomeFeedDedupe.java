package com.dsfish.bilitv.ui;

import com.dsfish.bilitv.model.CardItem;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 首页列表去重规则：历史翻页按 bvid / epId 去重，关注开播按 roomId 去重；
 * 关注开播整页都是已存在卡片时，说明已经翻到底。
 */
final class HomeFeedDedupe {

    static final class Result {
        final List<CardItem> items;
        final boolean followExhausted;

        Result(List<CardItem> items, boolean followExhausted) {
            this.items = items;
            this.followExhausted = followExhausted;
        }
    }

    static Result filter(int tab, List<CardItem> items, List<CardItem> existing,
                         boolean cacheRefresh) {
        if (tab != MainActivity.TAB_HISTORY && tab != MainActivity.TAB_FOLLOW) {
            return new Result(items, false);
        }
        Set<String> seen = new HashSet<>();
        if (!cacheRefresh && existing != null) {
            for (CardItem c : existing) seen.add(key(c));
        }
        List<CardItem> uniq = new ArrayList<>(items == null ? 0 : items.size());
        if (items != null) {
            for (CardItem c : items) {
                String k = key(c);
                // 无 bvid / epId / roomId 的条目没有稳定身份，不能统一按同一个空 key 去重成一条
                if (k.isEmpty() || seen.add(k)) uniq.add(c);
            }
        }
        boolean followExhausted = tab == MainActivity.TAB_FOLLOW
                && uniq.isEmpty() && items != null && !items.isEmpty();
        return new Result(uniq, followExhausted);
    }

    /** 历史 / 关注去重键：与 CardListDiff.stableKey 共用同一套稳定标识规则 */
    static String key(CardItem c) {
        return CardListDiff.stableKey(c);
    }

    private HomeFeedDedupe() {
    }
}