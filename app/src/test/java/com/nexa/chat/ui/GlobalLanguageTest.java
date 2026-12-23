package com.nexa.chat.ui;

import static org.junit.Assert.*;
import org.junit.Test;

public class GlobalLanguageTest {
    @Test public void localeRoundTrips() {
        assertEquals(13, Languages.TAGS.length);
        for (int i=0;i<Languages.TAGS.length;i++) assertEquals(i, Languages.index(Languages.TAGS[i]));
        assertEquals(4,Languages.index("zh-TW"));
        assertEquals(3,Languages.index("zh-CN"));
        assertEquals(11,Languages.index("in-ID"));
    }
    @Test public void rejectNonText() {
        for (String raw : new String[]{"12345","🌀","12345678-1234-1234-1234-1234567890ab",
                "geo:10,20","https://example.org/q","see www.example.com","10.232, 106.33","X".repeat(4001)})
            assertFalse(TranslationEngine.eligible(raw));
    }
    @Test public void permitsUnicodeAndMixedScripts() {
        for (String raw : new String[]{"Chào bạn 🪻","你好世界","가족들과 함께","こんにちは世界","Some English và tiếng Việt"})
            assertTrue(TranslationEngine.eligible(raw));
    }
}
