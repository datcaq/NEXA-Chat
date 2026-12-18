package com.nexa.chat.lab;

import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class LabDeviceTest {
    @Test public void pcmRoundTripAndCancelledCaptureNeverOpensMic() {
        byte[] wave = LabTyped.wav(new byte[32000]);
        LabTyped.validate(wave);
        assertEquals(32044, wave.length);
        wave[22] = 2;
        assertThrows(IllegalArgumentException.class, () -> LabTyped.validate(wave));
        try (LabTransport lab = fixture()) {
            LabAudio audio = new LabAudio(new LabTyped(lab));
            audio.close();
            assertThrows(IOException.class, () -> audio.record(null, new AtomicBoolean(true)));
        }
    }

    @Test public void retiredScopeCannotDispatchOrPrompt() {
        LabTransport lab = fixture();
        lab.close();
        assertThrows(IOException.class, () -> lab.acknowledgeReceived(UUID.randomUUID()));
        assertThrows(IOException.class, () -> new LabTyped(lab).sendLocation(0, 0, null,
                () -> { throw new AssertionError(); }));
    }

    private LabTransport fixture() {
        Scope session = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        return new LabTransport(HttpUrl.get("https://localhost/"), new OkHttpClient(),
                new ChatAdmission(session, Type.DIRECT, UUID.randomUUID(), UUID.randomUUID(), 1), () -> true);
    }
}
