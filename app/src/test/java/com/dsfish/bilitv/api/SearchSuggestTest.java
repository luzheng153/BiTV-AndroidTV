package com.dsfish.bilitv.api;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SearchSuggestTest {

    @Test
    public void parsesValuePrefersCleanTextAndDeduplicates() {
        String json = "{\"code\":0,\"result\":{\"tag\":["
                + "{\"value\":\"鬼灭之刃\",\"name\":\"<em>鬼灭</em>之刃\"},"
                + "{\"value\":\"鬼灭之刃\",\"name\":\"<em>鬼灭</em>之刃\"},"
                + "{\"value\":\" 鬼灭游戏 \",\"name\":\"x\"},"
                + "{\"value\":\"\",\"name\":\"<em class=\\\"s\\\">鬼灭</em>学园\"}"
                + "]}}";
        List<String> out = SearchSuggest.parse(json, 10);
        assertEquals(3, out.size());
        assertEquals("鬼灭之刃", out.get(0));
        assertEquals("鬼灭游戏", out.get(1));
        assertEquals("鬼灭学园", out.get(2));
    }

    @Test
    public void respectsMaxLimitAndStripsControlChars() {
        StringBuilder sb = new StringBuilder("{\"result\":{\"tag\":[");
        for (int i = 0; i < 15; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"value\":\"词").append(i).append("\n\"}");
        }
        sb.append("]}}");
        List<String> out = SearchSuggest.parse(sb.toString(), SearchSuggest.MAX_ITEMS);
        assertEquals(SearchSuggest.MAX_ITEMS, out.size());
        assertEquals("词0", out.get(0));
        for (String s : out) assertTrue(!s.contains("\n"));
    }

    @Test
    public void errorOrMalformedResponsesReturnEmptyList() {
        assertTrue(SearchSuggest.parse("{\"code\":-400,\"result\":{\"tag\":[{\"value\":\"a\"}]}}", 9).isEmpty());
        assertTrue(SearchSuggest.parse("not json", 9).isEmpty());
        assertTrue(SearchSuggest.parse(null, 9).isEmpty());
        assertTrue(SearchSuggest.parse("{\"result\":{}}", 9).isEmpty());
        assertTrue(SearchSuggest.parse("{\"result\":{\"tag\":[]}}", 0).isEmpty());
    }
}
