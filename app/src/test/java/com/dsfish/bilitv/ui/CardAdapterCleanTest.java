package com.dsfish.bilitv.ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class CardAdapterCleanTest {

    @Test
    public void stripsEmojiZeroWidthControlAndUnsupportedGlyphs() {
        // "柯南🎬\u200B高能\uFE0F☃ " -> emoji/零宽/变体符剥掉，雪花字形不支持剥掉，保留中文与 ASCII
        String in = "  柯南\uD83C\uDFAC\u200B高能\uFE0F☃\nABC ";
        String out = CardAdapter.cleanFiltered(in, new CardAdapter.GlyphLookup() {
            @Override
            public boolean ok(char c) {
                return c != '☃';
            }
        });
        assertEquals("柯南高能ABC", out);
    }

    @Test
    public void nullEmptyAndAllFilteredAreSafe() {
        assertEquals("", CardAdapter.cleanFiltered(null, null));
        assertEquals("", CardAdapter.cleanFiltered("", null));
        assertEquals("", CardAdapter.cleanFiltered("\uD83D\uDE00", null));
        // lookup 为 null 时不调用字形探测
        assertEquals("abc中文", CardAdapter.cleanFiltered("abc中文", null));
    }
}
