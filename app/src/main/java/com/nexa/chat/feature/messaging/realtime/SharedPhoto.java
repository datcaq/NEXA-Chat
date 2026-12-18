package com.nexa.chat.feature.messaging.realtime;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.UUID;

/** Only the explicitly shared, freshly verified image. No filesystem paths or network URLs. */
public final class SharedPhoto extends ContentProvider {
    private static volatile Lease current;
    private static final class Lease {
        final java.lang.ref.WeakReference<ConversationImages> owner;
        final Uri uri;
        final String mime;
        final byte[] bytes;
        final long until=SystemClock.elapsedRealtime()+60000;
        Lease(Context context, ConversationImages scope,String mime,byte[] bytes) {
            owner=new java.lang.ref.WeakReference<>(scope);
            this.mime=mime;
            this.bytes=bytes;
            uri=new Uri.Builder().scheme("content").authority(context.getPackageName()+".sharedphoto")
                    .appendPath(UUID.randomUUID().toString()).build();
        }
        boolean active() {
            var scope=owner.get();
            return current==this && SystemClock.elapsedRealtime()<until && scope!=null && scope.valid();
        }
    }
    static void retire(ConversationImages scope) {
        var item=current;
        if (item!=null && item.owner.get()==scope) current=null;
    }
    static void share(Context host,ConversationImages scope,String mime,byte[] data) {
        Lease item=new Lease(host,scope,mime,data);
        current=item;
        Uri uri=item.uri;
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            Lease lease=current;
            if (lease!=null && uri.equals(lease.uri)) current=null;
        },60000);
        var intent=new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM,uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri("",uri));
        try { host.startActivity(Intent.createChooser(intent,null)); }
        catch (ActivityNotFoundException absent) { retire(scope); }
    }
    private Lease lookup(Uri uri) {
        Lease item=current;
        return item!=null && item.uri.equals(uri) && item.active() ? item : null;
    }
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { var lease=lookup(uri); return lease==null ? null : lease.mime; }
    @Override public Cursor query(Uri uri,String[] projection,String sel,String[] args,String sort) {
        var item=lookup(uri);
        if (item==null) return null;
        var cursor=new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE});
        cursor.addRow(new Object[]{"image/png".equals(item.mime) ? "NEXA.png" : "NEXA.jpg",item.bytes.length});
        return cursor;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        Lease item=lookup(uri);
        if (item==null || !"r".equals(mode)) throw new FileNotFoundException();
        return openPipeHelper(uri,item.mime,null,item,(fd,u,m,o,lease) -> {
            try(var output=new FileOutputStream(fd.getFileDescriptor())) {
                for(int i=0;i<lease.bytes.length && lease.active();i+=8192)
                    output.write(lease.bytes,i,Math.min(8192,lease.bytes.length-i));
            } catch(IOException ignored) {}
        });
    }
    @Override public Uri insert(Uri uri,ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri,ContentValues values,String s,String[] args) { return 0; }
    @Override public int delete(Uri uri,String s,String[] args) { return 0; }
}
