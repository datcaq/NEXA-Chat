package com.nexa.chat.feature.auth.session;

import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.UUID;
import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.*;

public class SessionVaultTest {
    private final Context context = ApplicationProvider.getApplicationContext();
    private final String alias = "test." + UUID.randomUUID();
    private final File file = new File(context.getNoBackupFilesDir(), alias);
    private final SessionVault vault = reopen();
    private final UUID account = UUID.randomUUID(), sid = UUID.randomUUID();
    private final String token = UUID.randomUUID().toString();

    private SessionVault reopen() { return new SessionVault(context, "https://host.invalid", alias); }
    private void save() throws Exception {
        vault.write(new SessionVault.Entry(account, sid, token, false));
    }
    @After public void clear() { vault.clear(); }

    @Test public void encryptedReopenAndLogout() throws Exception {
        save();
        byte[] first = Files.readAllBytes(file.toPath());
        assertFalse(new String(first, StandardCharsets.ISO_8859_1).contains(token));
        save();
        assertFalse(java.util.Arrays.equals(first, Files.readAllBytes(file.toPath())));
        var restored = reopen().read();
        assertEquals(account, restored.account);
        assertEquals(sid, restored.sid);
        assertTrue(token.equals(restored.token));
        vault.clear();
        assertNull(reopen().read());
    }

    @Test public void rotationSurvivesRestartAndSwitch() throws Exception {
        save();
        vault.write(new SessionVault.Entry(account, sid, token, true));
        assertTrue(reopen().read().sent);
        String next = UUID.randomUUID().toString();
        vault.write(new SessionVault.Entry(account, sid, next, false));
        assertTrue(next.equals(reopen().read().token));
        assertFalse(reopen().read().sent);
        vault.clear();
        UUID other = UUID.randomUUID();
        vault.write(new SessionVault.Entry(other, UUID.randomUUID(), UUID.randomUUID().toString(), false));
        assertEquals(other, reopen().read().account);
    }

    private void denied(SessionVault target) {
        try { target.read(); fail("Invalid record accepted"); }
        catch (Exception expected) { }
    }

    @Test public void wrongOriginAndCorruptionFailClosed() throws Exception {
        save();
        denied(new SessionVault(context, "https://other.invalid", alias));
        byte[] bytes = Files.readAllBytes(file.toPath());
        bytes[bytes.length - 1] ^= 1;
        Files.write(file.toPath(), bytes);
        denied(reopen());
    }

    @Test public void missingKeyDoesNotRegenerateForDecryption() throws Exception {
        save();
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        ks.deleteEntry(alias);
        denied(reopen());
        assertFalse(ks.containsAlias(alias));
    }
}
