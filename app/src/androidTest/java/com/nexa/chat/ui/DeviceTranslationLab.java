package com.nexa.chat.ui;

import org.junit.Test;
import org.junit.runner.RunWith;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import static org.junit.Assert.*;

/** Explicit opt-in only. Uses test sentences, never a live account. */
@RunWith(AndroidJUnit4.class)
public class DeviceTranslationLab {
    @Test public void vietnameseToEnglishAndBack() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(androidx.test.platform.app.InstrumentationRegistry
                .getArguments().getString("downloadModels")));
        DeviceEngine engine = new DeviceEngine();
        String vi = "Hôm nay trời rất đẹp và tôi muốn đi dạo cùng gia đình.";
        String en = engine.translate(vi, "en", true, lang -> {});
        assertFalse(en.trim().isEmpty());
        assertNotEquals(vi, en);
        assertTrue(engine.installed().contains("vi"));
        String result = engine.translate("Today is a beautiful day and I want to walk with my family.",
                "vi", true, lang -> {});
        assertFalse(result.trim().isEmpty());
    }
}
