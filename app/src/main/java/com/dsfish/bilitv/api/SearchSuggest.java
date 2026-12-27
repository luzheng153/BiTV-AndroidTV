package com.dsfish.bilitv.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 搜索联想词：s.search.bilibili.com/main/suggest（无需 WBI 签名）。
 * 解析用 Gson，保证纯 JVM 单元测试可直接跑，不依赖 android.jar 里的 org.json 桩。
 */
public final class SearchSuggest {

    private static final String ENDPOINT = "https://s.search.bilibili.com/main/suggest?term=";
    private static final String REF_SEARCH = "https://search.bilibili.com/";
    public static final int MAX_ITEMS = 9;

    private SearchSuggest() {
    }

    /** 后台线程调用：返回去重、去空白、最多 max 条的联想词列表。 */
    public static List<String> suggest(String term, int max) throws Exception {
        String t = term == null ? "" : term.trim();
        if (t.isEmpty()) return new ArrayList<>();
        String json = Http.get(ENDPOINT + URLEncoder.encode(t, "UTF-8"), REF_SEARCH);
        return parse(json, max);
    }

    /** 纯 Java 解析：优先取 value（纯文本），没有时剥掉 name 里的 &lt;em&gt; 高亮标签。 */
    public static List<String> parse(String json, int max) {
        List<String> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty() || max <= 0) return out;
        Set<String> seen = new LinkedHashSet<>();
        try {
            JsonElement rootEl = JsonParser.parseString(json);
            if (rootEl == null || !rootEl.isJsonObject()) return out;
            JsonObject root = rootEl.getAsJsonObject();
            JsonElement codeEl = root.get("code");
            if (codeEl != null && codeEl.isJsonPrimitive() && codeEl.getAsJsonPrimitive().isNumber()
                    && codeEl.getAsInt() != 0) {
                return out;
            }
            JsonElement resEl = root.get("result");
            if (resEl == null || !resEl.isJsonObject()) return out;
            JsonElement tagEl = resEl.getAsJsonObject().get("tag");
            if (tagEl == null || !tagEl.isJsonArray()) return out;
            JsonArray tags = tagEl.getAsJsonArray();
            for (int i = 0; i < tags.size() && seen.size() < max; i++) {
                JsonElement item = tags.get(i);
                if (item == null || !item.isJsonObject()) continue;
                JsonObject o = item.getAsJsonObject();
                String value = strOrEmpty(o.get("value"));
                String cleaned = cleanKeyword(value);
                if (cleaned.isEmpty()) {
                    cleaned = cleanKeyword(stripTags(strOrEmpty(o.get("name"))));
                }
                if (!cleaned.isEmpty() && seen.add(cleaned)) {
                    out.add(cleaned);
                }
            }
        } catch (Exception e) {
            return new ArrayList<>();
        }
        return out;
    }

    private static String strOrEmpty(JsonElement el) {
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) return "";
        try {
            return el.getAsString();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String stripTags(String s) {
        if (s == null || s.indexOf('<') < 0) return s == null ? "" : s;
        StringBuilder sb = new StringBuilder(s.length());
        boolean inTag = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '<') inTag = true;
            else if (c == '>') inTag = false;
            else if (!inTag) sb.append(c);
        }
        return sb.toString();
    }

    private static String cleanKeyword(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F || (c >= 0x200B && c <= 0x200F) || c == 0xFEFF) continue;
            sb.append(c);
        }
        return sb.toString().trim();
    }
}
