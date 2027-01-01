package com.dsfish.bilitv.ui;

import com.dsfish.bilitv.model.CardItem;

import java.util.ArrayList;
import java.util.List;

/**
 * 卡片列表增量更新规划：前后列表前缀 key 一致时，仅标记文字变化项走 payload 局部刷新，
 * 尾部多出的卡片走 rangeInserted、少掉的卡片走 rangeRemoved；顺序不匹配才回退整表替换。
 * 纯 Java 实现，便于 JVM 单测覆盖。
 */
final class CardListDiff {

    static final int CHANGE_NONE = 0;
    static final int CHANGE_TEXT = 1;
    static final int CHANGE_FULL = 2;

    static final int OP_CHANGE_TEXT = 1;
    static final int OP_CHANGE_FULL = 2;
    static final int OP_INSERT = 3;
    static final int OP_REMOVE = 4;

    static final class Op {
        final int kind;
        final int start;
        final int count;

        Op(int kind, int start, int count) {
            this.kind = kind;
            this.start = start;
            this.count = count;
        }
    }

    static final class ApplyResult {
        final boolean fallbackReplace;
        final List<Op> ops;

        ApplyResult(boolean fallbackReplace, List<Op> ops) {
            this.fallbackReplace = fallbackReplace;
            this.ops = ops;
        }
    }

    static final class Plan {
        final boolean fallbackReplace;
        final int keepCount;
        /** 与 oldItems 前 keepCount 项一一对应：0 不变、1 仅文字 payload、2 需完整重绑 */
        final int[] changes;

        Plan(boolean fallbackReplace, int keepCount, int[] changes) {
            this.fallbackReplace = fallbackReplace;
            this.keepCount = keepCount;
            this.changes = changes;
        }
    }

    static Plan plan(List<CardItem> oldItems, List<CardItem> newItems) {
        return plan(oldItems, newItems, null);
    }

    /**
     * @param newTails 与 newItems 一一对应的当前渲染尾文案（只对含相对时间的卡片计算），
     *                 用于识别时间戳没变但跨过零点 / 天数后「今天 / 昨天 / 3天前」已变化的情况。
     */
    static Plan plan(List<CardItem> oldItems, List<CardItem> newItems, List<String> newTails) {
        int oldSize = oldItems == null ? 0 : oldItems.size();
        int newSize = newItems == null ? 0 : newItems.size();
        if (oldSize == 0 || newSize == 0) {
            return new Plan(false, 0, new int[0]);
        }
        int min = Math.min(oldSize, newSize);
        int prefix = 0;
        while (prefix < min) {
            String oldKey = stableKey(oldItems.get(prefix));
            String newKey = stableKey(newItems.get(prefix));
            if (oldKey.isEmpty() || !oldKey.equals(newKey)) break;
            prefix++;
        }
        // 只有整段较短列表都能按原顺序匹配上才做前缀增量；出现错位/重排直接整表替换，避免索引错乱。
        if (prefix < min) {
            return new Plan(true, 0, new int[0]);
        }
        int[] changes = new int[prefix];
        for (int i = 0; i < prefix; i++) {
            String newTail = newTails != null && i < newTails.size() ? newTails.get(i) : null;
            changes[i] = classify(oldItems.get(i), newItems.get(i), newTail);
        }
        return new Plan(false, prefix, changes);
    }

    /**
     * 应用列表增量：先按计划改 data，再返回与旧实现一致的通知序列；
     * fallbackReplace=true 时调用方需走 clear + addAll，本方法不改 data。
     */
    static ApplyResult apply(List<CardItem> data, List<CardItem> newItems, List<String> newTails) {
        List<Op> ops = new ArrayList<>();
        int oldSize = data.size();
        Plan plan = plan(data, newItems, newTails);
        if (plan.fallbackReplace) {
            return new ApplyResult(true, ops);
        }
        int keep = plan.keepCount;
        for (int i = 0; i < keep; i++) {
            CardItem item = newItems.get(i);
            String newTail = newTails != null && i < newTails.size() ? newTails.get(i) : null;
            if (item != null && newTail != null) {
                item.renderedTail = newTail;
            }
            data.set(i, item);
        }
        // 相邻同类型变更合并成一次 range 通知。
        int i = 0;
        while (i < keep) {
            int change = plan.changes[i];
            if (change == CHANGE_NONE) {
                i++;
                continue;
            }
            int j = i + 1;
            while (j < keep && plan.changes[j] == change) j++;
            int kind = change == CHANGE_TEXT ? OP_CHANGE_TEXT : OP_CHANGE_FULL;
            ops.add(new Op(kind, i, j - i));
            i = j;
        }
        int newSize = newItems.size();
        if (newSize > oldSize) {
            data.addAll(newItems.subList(keep, newSize));
            ops.add(new Op(OP_INSERT, keep, newSize - oldSize));
        } else if (newSize < oldSize) {
            data.subList(newSize, oldSize).clear();
            ops.add(new Op(OP_REMOVE, newSize, oldSize - newSize));
        }
        return new ApplyResult(false, ops);
    }

    static int classify(CardItem a, CardItem b) {
        return classify(a, b, null);
    }

    static int classify(CardItem a, CardItem b, String newTail) {
        if (a == b) {
            return relativeTailChanged(a, newTail) ? CHANGE_TEXT : CHANGE_NONE;
        }
        if (needsFullBind(a, b)) return CHANGE_FULL;
        if (sameText(a, b, newTail)) return CHANGE_NONE;
        return CHANGE_TEXT;
    }

    /** 封面或布局类型变化才需要完整重绑（重新加载 Glide / 切换 ViewHolder 布局结构）。 */
    static boolean needsFullBind(CardItem a, CardItem b) {
        if (a == null || b == null) return a != b;
        if (a.type != b.type) return true;
        return !sameString(a.cover, b.cover);
    }

    /** 除封面外所有展示字段一致时可完全跳过绑定，仅替换数据对象（点击时仍能拿到最新进度等字段）。 */
    static boolean sameText(CardItem a, CardItem b) {
        return sameText(a, b, null);
    }

    static boolean sameText(CardItem a, CardItem b, String newTail) {
        if (a == null || b == null) return a == b;
        return a.type == b.type
                && sameString(a.title, b.title)
                && sameString(a.author, b.author)
                && sameString(a.duration, b.duration)
                && sameString(a.badge, b.badge)
                && sameString(a.corner, b.corner)
                && a.rank == b.rank
                && a.watchAt == b.watchAt
                && a.pubAt == b.pubAt
                && a.living == b.living
                && sameString(a.text, b.text)
                && !relativeTailChanged(a, newTail);
    }

    /** 上次绑定时显示的相对时间尾文案和当前应显示的不一致（例如跨过零点后「今天」变「昨天」）。 */
    private static boolean relativeTailChanged(CardItem a, String newTail) {
        return a != null && newTail != null && a.renderedTail != null
                && !newTail.equals(a.renderedTail);
    }

    /** 卡片稳定标识：优先视频 bvid、直播间 roomId、番剧 epId，其余按类型 id 兜底；无标识返回空串。 */
    static String stableKey(CardItem c) {
        if (c == null) return "";
        if (c.bvid != null && !c.bvid.isEmpty()) return "b:" + c.bvid;
        if (c.type == CardItem.TYPE_LIVE && c.roomId > 0) return "l:" + c.roomId;
        if (c.epId > 0) return "e:" + c.epId;
        if (c.type == CardItem.TYPE_FOLDER && c.mediaId > 0) return "f:" + c.mediaId;
        if (c.type == CardItem.TYPE_ZONE && c.zoneId != 0) return "z:" + c.zoneId;
        if (c.type == CardItem.TYPE_USER && c.mid > 0) return "u:" + c.mid;
        if (c.dynId > 0) return "d:" + c.dynId;
        if (c.roomId > 0) return "l:" + c.roomId;
        if (c.mediaId > 0) return "f:" + c.mediaId;
        if (c.mid > 0) return "u:" + c.mid;
        if (c.zoneId != 0) return "z:" + c.zoneId;
        return "";
    }

    private static boolean sameString(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private CardListDiff() {
    }
}
