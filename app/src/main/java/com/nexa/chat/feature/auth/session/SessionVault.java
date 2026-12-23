package com.nexa.chat.feature.auth.session;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.*;
import java.security.KeyStore;
import java.util.UUID;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import static java.nio.charset.StandardCharsets.UTF_8;

/** One private, non-backup record. An interrupted exchange is never replayable. */
final class SessionVault {
    private final String alias;
    private final AtomicFile file;
    private final byte[] origin;

    SessionVault(Context context, String base) {
        this(context, base, "nexa.session.v1");
    }

    SessionVault(Context context, String base, String alias) {
        this.alias = alias;
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), alias));
        origin = base.getBytes(UTF_8);
    }

    static final class Entry {
        final UUID account, sid;
        final String token;
        final boolean sent;
        Entry(UUID account, UUID sid, String token, boolean sent) {
            this.account = account;
            this.sid = sid;
            this.token = token;
            this.sent = sent;
        }
    }

    private KeyStore store() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        return ks;
    }

    private SecretKey key(boolean create) throws Exception {
        SecretKey key = (SecretKey) store().getKey(alias, null);
        if (key != null) return key;
        if (!create) throw new IOException("Missing session key");
        KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return generator.generateKey();
    }

    Entry read() throws Exception {
        byte[] data;
        try { data = file.readFully(); }
        catch (FileNotFoundException empty) { return null; }
        if (data.length < 29 || data.length > 8192) throw new IOException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, data, 0, 12));
        cipher.updateAAD(origin);
        byte[] plain = cipher.doFinal(data, 12, data.length - 12);
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(plain))) {
            return new Entry(UUID.fromString(input.readUTF()), UUID.fromString(input.readUTF()),
                    input.readUTF(), input.readBoolean());
        } finally { java.util.Arrays.fill(plain, (byte) 0); }
    }

    void write(Entry entry) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        cipher.updateAAD(origin);
        if (cipher.getIV().length != 12) throw new IOException();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(new CipherOutputStream(bytes, cipher));
        try (DataOutputStream stream = output) {
            stream.writeUTF(entry.account.toString());
            stream.writeUTF(entry.sid.toString());
            stream.writeUTF(entry.token);
            stream.writeBoolean(entry.sent);
        }
        FileOutputStream target = file.startWrite();
        try {
            target.write(cipher.getIV());
            bytes.writeTo(target);
            target.getFD().sync();
            file.finishWrite(target);
        } catch (IOException failure) {
            file.failWrite(target);
            throw failure;
        }
        Entry check = read();
        if (check == null || check.sent != entry.sent || !entry.token.equals(check.token)
                || !entry.account.equals(check.account) || !entry.sid.equals(check.sid)) throw new IOException();
    }

    void clear() {
        file.delete();
        try { store().deleteEntry(alias); }
        catch (Exception unavailable) { /* Ciphertext already removed. */ }
    }
}
