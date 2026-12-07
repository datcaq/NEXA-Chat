package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Test;
import org.w3c.dom.Element;

public class DirectMessagingResourceTest {
    @Test public void directChatAndListHaveEnglishAndVietnameseParity() throws Exception {
        verify("strings_realtime.xml", true);
        verify("strings_messaging.xml", false);
    }

    private static void verify(String file, boolean distinct) throws Exception {
        var english = strings("values", file);
        var vietnamese = strings("values-vi", file);
        assertFalse(english.isEmpty());
        assertEquals(english.keySet(), vietnamese.keySet());
        for (var name : english.keySet()) {
            assertFalse(name, vietnamese.get(name).isBlank());
            if (distinct) assertNotEquals(name, english.get(name), vietnamese.get(name));
            assertEquals(name, english.get(name).contains("%1$s"), vietnamese.get(name).contains("%1$s"));
        }
    }

    private static Map<String, String> strings(String folder, String file) throws Exception {
        var path = Path.of("src", "main", "res", folder, file);
        var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(path.toFile());
        var entries = document.getElementsByTagName("string");
        var result = new LinkedHashMap<String, String>();
        for (int index = 0; index < entries.getLength(); index++) {
            var entry = (Element) entries.item(index);
            assertNull(result.put(entry.getAttribute("name"), entry.getTextContent()));
        }
        return result;
    }
}
