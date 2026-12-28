package com.dsfish.bilitv.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 弹幕屏蔽关键词：本地偏好存储 + 纯字符串包含匹配（不区分大小写）。
 * 视频 / 番剧与直播弹幕共用同一份列表，修改后立即生效。
 */
public final class DanmakuBlockSettings {

    private static final String KEY_KEYWORDS = "dm_block_keywords";

    /** 最多保存的屏蔽词数量，避免设置列表过长 */
    public static final int MAX_KEYWORDS = 50;
    /** 单个关键词最大长度（字符） */
    public static final int MAX_KEYWORD_LENGTH = 40;

    public static final int ADD_OK = 0;
    public static final int ADD_EMPTY = 1;
    public static final int ADD_TOO_LONG = 2;
    public static final int ADD_DUPLICATE = 3;
    public static final int ADD_LIMIT = 4;

    private static volatile List<String> cachedKeywords;
    private static volatile List<String> cachedNormalized;

    private DanmakuBlockSettings() {
    }

    /** 从 SharedPreferences 重新载入；设置修改后同步更新内存缓存。 */
    public static synchronized void reload() {
        reloadLocked(Sp.get(KEY_KEYWORDS, ""));
    }

    private static void ensureLoaded() {
        if (cachedKeywords != null) return;
        reload();
    }

    private static void reloadLocked(String raw) {
        List<String> list = parse(raw);
        List<String> normalized = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            normalized.add(list.get(i).toLowerCase(Locale.ROOT));
        }
        cachedNormalized = Collections.unmodifiableList(normalized);
        cachedKeywords = Collections.unmodifiableList(list);
    }

    /** 当前屏蔽词（只读，保持添加顺序）。 */
    public static List<String> keywords() {
        ensureLoaded();
        return cachedKeywords;
    }

    public static int count() {
        ensureLoaded();
        return cachedKeywords.size();
    }

    /** 弹幕文本是否命中任一屏蔽词（包含即命中，不区分大小写）。 */
    public static boolean isBlocked(String text) {
        if (text == null || text.isEmpty()) return false;
        ensureLoaded();
        List<String> normalized = cachedNormalized;
        if (normalized == null || normalized.isEmpty()) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        for (int i = 0; i < normalized.size(); i++) {
            String keyword = normalized.get(i);
            if (!keyword.isEmpty() && lower.contains(keyword)) return true;
        }
        return false;
    }

    /**
     * 添加一个关键词。
     *
     * @return {@link #ADD_OK} 或对应的失败原因
     */
    public static int addKeyword(String raw) {
        String keyword = normalize(raw);
        if (keyword.isEmpty()) return ADD_EMPTY;
        if (keyword.length() > MAX_KEYWORD_LENGTH) return ADD_TOO_LONG;
        synchronized (DanmakuBlockSettings.class) {
            List<String> list = new ArrayList<>(keywords());
            String lower = keyword.toLowerCase(Locale.ROOT);
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).toLowerCase(Locale.ROOT).equals(lower)) {
                    return ADD_DUPLICATE;
                }
            }
            if (list.size() >= MAX_KEYWORDS) return ADD_LIMIT;
            list.add(keyword);
            saveLocked(list);
            return ADD_OK;
        }
    }

    /** 删除指定关键词；返回是否确实删掉了。 */
    public static boolean removeKeyword(String keyword) {
        if (keyword == null) return false;
        String target = normalize(keyword).toLowerCase(Locale.ROOT);
        if (target.isEmpty()) return false;
        synchronized (DanmakuBlockSettings.class) {
            List<String> list = new ArrayList<>(keywords());
            boolean removed = false;
            for (int i = list.size() - 1; i >= 0; i--) {
                if (list.get(i).toLowerCase(Locale.ROOT).equals(target)) {
                    list.remove(i);
                    removed = true;
                }
            }
            if (removed) saveLocked(list);
            return removed;
        }
    }

    public static void clear() {
        synchronized (DanmakuBlockSettings.class) {
            Sp.put(KEY_KEYWORDS, "");
            cachedKeywords = Collections.emptyList();
            cachedNormalized = Collections.emptyList();
        }
    }

    private static void saveLocked(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(list.get(i));
        }
        String raw = sb.toString();
        Sp.put(KEY_KEYWORDS, raw);
        reloadLocked(raw);
    }

    private static List<String> parse(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        String[] parts = raw.split("\n");
        for (int i = 0; i < parts.length; i++) {
            String keyword = normalize(parts[i]);
            if (keyword.isEmpty()) continue;
            if (keyword.length() > MAX_KEYWORD_LENGTH) {
                keyword = keyword.substring(0, MAX_KEYWORD_LENGTH).trim();
            }
            if (keyword.isEmpty() || out.size() >= MAX_KEYWORDS) continue;
            String lower = keyword.toLowerCase(Locale.ROOT);
            boolean duplicate = false;
            for (int j = 0; j < out.size(); j++) {
                if (out.get(j).toLowerCase(Locale.ROOT).equals(lower)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) out.add(keyword);
        }
        return out;
    }

    /** 去掉首尾空白并把换行折叠为空格，避免存储分隔符冲突。 */
    private static String normalize(String raw) {
        if (raw == null) return "";
        return raw.replace('\r', ' ').replace('\n', ' ').trim();
    }

    /** 单元测试用：清空静态缓存，避免用例之间互相影响。 */
    static void resetForTest() {
        synchronized (DanmakuBlockSettings.class) {
            cachedKeywords = null;
            cachedNormalized = null;
        }
    }
}