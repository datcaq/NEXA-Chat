package com.nexa.chat.ui;
import static org.junit.Assert.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.R;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class GlobalResourceTest {
    @Test public void allTwelveLocalizedHomeLabels() {
        var ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String[] expected = {"Messages","Tin nhắn","","消息","訊息","メッセージ","메시지","ข้อความ",
                "Messages","Nachrichten","Mensajes","Pesan","Сообщения"};
        for (int i=0;i<expected.length;i++) {
            if (i==2) continue;
            var cfg = new android.content.res.Configuration(ctx.getResources().getConfiguration());
            cfg.setLocale(java.util.Locale.forLanguageTag(Languages.TAGS[i]));
            var target = ctx.createConfigurationContext(cfg);
            assertEquals(Languages.TAGS[i],expected[i],target.getString(R.string.home_messages));
            assertFalse(target.getString(R.string.tr_translate).isEmpty());
        }
    }
    @Test public void realLanguageIdOnDevice() throws Exception {
        try (var id=com.google.mlkit.nl.languageid.LanguageIdentification.getClient()) {
            assertEquals("vi",com.google.android.gms.tasks.Tasks.await(id.identifyLanguage(
                    "Hôm nay trời rất đẹp và tôi muốn đi dạo cùng gia đình."),30,java.util.concurrent.TimeUnit.SECONDS));
        }
    }
}
