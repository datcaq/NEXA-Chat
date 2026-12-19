package com.nexa.chat.feature.messaging.realtime;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.os.storage.StorageManager;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.OsConstants;
import java.io.*;
import java.lang.ref.WeakReference;
import java.util.UUID;

/** A single read-only grant for an explicitly selected file. No paths, tokens or network URLs. */
public final class SharedPhoto extends ContentProvider {
    private static final long TTL_MS = 60_000;
    private static volatile Lease current;

    private static final class Lease {
        final WeakReference<ConversationImages> owner;
        final Context app;
        final Uri uri;
        final String mime;
        final ScopedMediaData data;
        final long until = SystemClock.elapsedRealtime() + TTL_MS;

        Lease(Context context, ConversationImages scope, String mime, ScopedMediaData data) {
            app = context.getApplicationContext();
            owner = new WeakReference<>(scope);
            this.mime = mime;
            this.data = data;
            uri = new Uri.Builder().scheme("content").authority(app.getPackageName() + ".sharedphoto")
                    .appendPath(UUID.randomUUID().toString()).build();
        }

        boolean active() {
            var scope = owner.get();
            return current == this && SystemClock.elapsedRealtime() < until && scope != null && scope.valid();
        }
    }

    // Publication, replacement and retirement all run on the main thread.
    static void retire(ConversationImages scope) {
        var item = current;
        if (item != null && item.owner.get() == scope) expire(item.uri);
    }

    private static void expire(Uri uri) {
        var item = current;
        if (item == null || !item.uri.equals(uri)) return;
        current = null;
        item.data.close();
        try { item.app.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (SecurityException ignored) { /* The provider already rejects the retired URI. */ }
    }

    static Intent issue(Context host, ConversationImages scope, String mime, byte[] bytes, boolean viewPdf) {
        if (!scope.valid() || (viewPdf && !"application/pdf".equals(mime))) {
            ScopedMediaData.erase(bytes);
            return null;
        }
        var data = ScopedMediaData.take(mime, bytes);
        if (data == null) return null;
        var old = current;
        if (old != null) expire(old.uri);
        var item = new Lease(host, scope, mime, data);
        current = item;
        Uri uri = item.uri;
        new Handler(Looper.getMainLooper()).postDelayed(() -> expire(uri), TTL_MS);
        var intent = viewPdf
                ? new Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                : new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri);
        intent.setClipData(ClipData.newRawUri("", uri));
        return intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    static boolean launch(Context host, ConversationImages scope, String mime, byte[] bytes, boolean viewPdf) {
        var intent = issue(host, scope, mime, bytes, viewPdf);
        if (intent == null) return false;
        try {
            host.startActivity(viewPdf ? intent : Intent.createChooser(intent, null));
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            retire(scope);
            return false;
        }
    }

    private Lease lookup(Uri uri) {
        Lease item = current;
        return item != null && item.uri.equals(uri) && item.active() ? item : null;
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) {
        var lease = lookup(uri);
        return lease == null ? null : lease.mime;
    }
    @Override public Cursor query(Uri uri, String[] projection, String sel, String[] args, String sort) {
        var item = lookup(uri);
        if (item == null) return null;
        String[] columns = projection == null
                ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        var cursor = new MatrixCursor(columns, 1);
        var row = cursor.newRow();
        for (String column : columns) {
            if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add(item.data.displayName);
            else if (OpenableColumns.SIZE.equals(column)) row.add(item.data.size());
            else row.add(null);
        }
        return cursor;
    }

    // PDF readers and video consumers seek. One process-wide handler services read-only descriptors.
    private static final class Reads {
        static final Handler handler;
        static {
            var thread = new HandlerThread("NexaAttachmentRead");
            thread.start();
            handler = new Handler(thread.getLooper());
        }
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        Lease item = lookup(uri);
        if (item == null || !"r".equals(mode)) throw new FileNotFoundException();
        var storage = item.app.getSystemService(StorageManager.class);
        if (storage == null) throw new FileNotFoundException();
        try {
            return storage.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY,
                    new ProxyFileDescriptorCallback() {
                        private void requireActive() throws ErrnoException {
                            if (!item.active()) throw new ErrnoException("read", OsConstants.EACCES);
                        }
                        // The grant owns the data. A chooser may close its preview before the recipient opens it.
                        @Override public void onRelease() {}
                        @Override public long onGetSize() throws ErrnoException {
                            requireActive();
                            return item.data.size();
                        }
                        @Override public int onRead(long offset, int size, byte[] dest) throws ErrnoException {
                            requireActive();
                            return Math.max(0, item.data.read(offset, dest, 0, size));
                        }
                    }, Reads.handler);
        } catch (IOException failure) {
            throw new FileNotFoundException();
        }
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String s, String[] args) { return 0; }
    @Override public int delete(Uri uri, String s, String[] args) { return 0; }
}
