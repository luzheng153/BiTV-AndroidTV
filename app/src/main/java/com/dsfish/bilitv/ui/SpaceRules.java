package com.dsfish.bilitv.ui;

import com.dsfish.bilitv.api.BiliApi;

import java.util.List;

/** UP 主空间可纯 JVM 测试的判定规则（不持有 Android 视图或 Activity）。 */
final class SpaceRules {

    static final int LOAD_OK = 0;
    static final int LOAD_SKIP_BUSY_OR_ENDED = 1;
    static final int LOAD_NEED_LOGIN = 2;
    static final int LOAD_INVALID_COLLECTION = 3;

    private SpaceRules() {
    }

    static boolean isSelf(long targetMid, String selfUidText) {
        if (targetMid <= 0 || selfUidText == null) return false;
        try {
            long me = Long.parseLong(selfUidText);
            return me > 0 && me == targetMid;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static String statSummary(long fans, long archiveCount) {
        StringBuilder s = new StringBuilder();
        if (fans > 0) s.append(BiliApi.formatCount(fans)).append("粉丝");
        if (archiveCount > 0) {
            if (s.length() > 0) s.append(" · ");
            s.append(archiveCount).append("个投稿");
        }
        return s.toString();
    }

    /** 菜单内左右移动后的目标下标：0 为「全部视频投稿」，1..maxTarget 为各合集标签；越界返回 -1 */
    static int nextMenuTargetIndex(int currentIndex, int maxTargetInclusive, int delta) {
        int target = currentIndex + delta;
        if (target < 0 || target > maxTargetInclusive) return -1;
        return target;
    }

    /** 点合集标签时是否需要清空重拉：换了标签，或当前列表为空（空态/失败后重试） */
    static boolean shouldReloadCollection(boolean changed, int itemCount) {
        return changed || itemCount <= 0;
    }

    static int loadBlockReason(boolean loading, boolean hasMore, boolean collectionMode,
                               long collectionId, boolean loggedIn) {
        if (loading || !hasMore) return LOAD_SKIP_BUSY_OR_ENDED;
        if (!collectionMode && !loggedIn) return LOAD_NEED_LOGIN;
        if (collectionMode && collectionId <= 0) return LOAD_INVALID_COLLECTION;
        return LOAD_OK;
    }

    static boolean containsCollection(List<BiliApi.UpCollection> collections,
                                      BiliApi.UpCollection target) {
        if (target == null || collections == null) return false;
        for (BiliApi.UpCollection c : collections) {
            if (c != null && c.key().equals(target.key())) return true;
        }
        return false;
    }
}
