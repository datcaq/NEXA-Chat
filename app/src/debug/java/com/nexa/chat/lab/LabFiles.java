package com.nexa.chat.lab;

import android.net.Uri;
import android.widget.Toast;
import android.widget.ImageView;
import android.graphics.BitmapFactory;
import androidx.appcompat.app.AlertDialog;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.*;
import com.nexa.chat.feature.auth.session.SessionRepository;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import java.io.*;
import java.util.*;

/** The system picker pauses chat. Only user-selected URIs may cross that pause, never an upload. */
final class LabFiles {
    private final LabControls controls;
    private final ChatHost host;
    private final LabMedia media;
    private final List<UUID> uploaded = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<Uri> selected = new ArrayList<>();
    private UUID operation;
    private String caption;
    private static final Map<AppCompatActivity, Selection> pending = new WeakHashMap<>();

    static boolean matches(ChatAdmission a, ChatAdmission b) {
        return a.session.equals(b.session) && a.type == b.type && a.conversation.equals(b.conversation)
                && a.lineage.equals(b.lineage) && a.visibility == b.visibility;
    }

    private static final class Selection implements DefaultLifecycleObserver, Runnable {
        final AppCompatActivity activity;
        final ChatAdmission scope;
        final List<Uri> uris = new ArrayList<>();
        final android.os.Handler main;
        SessionRepository.Subscription watch;
        ActivityResultLauncher<String[]> launcher;

        Selection(ChatHost host) {
            activity = host.activity;
            scope = host.lab.scope;
            main = host.main;
            var auth = host.auth;
            var session = scope.session;
            Selection previous = pending.get(activity);
            if (previous != null) previous.run();
            pending.put(activity, this);
            activity.getLifecycle().addObserver(this);
            main.postDelayed(this, 120000);
            watch = auth.sessions().observe(main::post, snapshot -> {
                if (!auth.serverSessionId(session.account(), session.epoch())
                        .filter(session.sessionId()::equals).isPresent()) run();
            });
            launcher = activity.getActivityResultRegistry().register("lab-files-" + UUID.randomUUID(),
                    new ActivityResultContracts.OpenMultipleDocuments(), result -> {
                        if (pending.get(activity) != this) return;
                        if (result.isEmpty() || result.size() > 8 || new HashSet<>(result).size() != result.size()
                                || !auth.serverSessionId(session.account(), session.epoch())
                                        .filter(session.sessionId()::equals).isPresent()) {
                            run();
                            return;
                        }
                        for (Uri uri : result) {
                            if (!"content".equals(uri.getScheme())) { run(); return; }
                        }
                        uris.addAll(result);
                        Toast.makeText(activity, "Mở lại cùng nhóm để xác nhận gửi", Toast.LENGTH_LONG).show();
                    });
            try { launcher.launch(new String[]{"image/jpeg","image/png","video/mp4","application/pdf"}); }
            catch (RuntimeException unavailable) { run(); host.status("Không mở được bộ chọn"); }
        }

        @Override public void onDestroy(LifecycleOwner owner) { run(); }
        @Override public void run() {
            pending.remove(activity, this);
            uris.clear();
            main.removeCallbacks(this);
            activity.getLifecycle().removeObserver(this);
            if (launcher != null) launcher.unregister();
            if (watch != null) watch.close();
        }
    }

    LabFiles(LabControls controls) {
        this.controls = controls;
        host = controls.host;
        media = new LabMedia(host.lab);
        Selection choice = pending.get(host.activity);
        if (choice != null) {
            if (matches(choice.scope, host.lab.scope)) selected.addAll(choice.uris);
            choice.run();
        }
        if (!selected.isEmpty()) controls.feedback.setText(selected.size() + " tệp · nhập chú thích rồi mở Lab");
    }

    void options(Map<String,Runnable> menu) {
        if (selected.isEmpty()) menu.put("Chọn 1–8 tệp", () -> new Selection(host));
        else {
            menu.put(caption == null ? "Gửi tệp với chú thích" : "Thử lại cùng thao tác", this::send);
            menu.put("Hủy tệp", this::cancel);
        }
        menu.put("Tải tệp theo tin nhắn", this::list);
    }

    private byte[] read(Uri uri, String mime) throws IOException {
        int limit;
        switch (mime) {
            case "image/jpeg": case "image/png": limit = 8; break;
            case "application/pdf": limit = 16; break;
            case "video/mp4": limit = 32; break;
            default: throw new IOException();
        }
        try (var stream = host.activity.getContentResolver().openInputStream(uri)) {
            if (stream == null) throw new IOException();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[16384];
            for (;;) {
                host.lab.check();
                int n = stream.read(chunk);
                if (n == -1) break;
                if (n == 0 || buffer.size() + n > limit * 1048576) throw new IOException();
                buffer.write(chunk, 0, n);
            }
            return buffer.toByteArray();
        }
    }

    private final List<UUID> keys = new ArrayList<>();
    private void send() {
        if (controls.busy || host.actions().selected() != null || host.actions().pending() != null) return;
        if (caption == null) {
            String text = controls.input.getText().toString();
            if (text.trim().isEmpty()) { host.status("Cần chú thích"); return; }
            caption = text;
            operation = UUID.randomUUID();
            for (Uri ignored : selected) keys.add(UUID.randomUUID());
        }
        List<Uri> files = new ArrayList<>(selected);
        List<UUID> ids = new ArrayList<>(keys);
        String body = caption;
        UUID client = operation;
        controls.task(() -> {
            while (uploaded.size() < files.size()) {
                host.lab.check();
                int index = uploaded.size();
                Uri uri = files.get(index);
                String mime = host.activity.getContentResolver().getType(uri);
                byte[] bytes = read(uri, mime);
                host.main.post(() -> {
                    if (host.active()) host.status("Đang tải lên " + (index + 1) + "/" + files.size());
                });
                try {
                    uploaded.add(media.upload(ids.get(index), mime, bytes));
                    if (!host.lab.current()) { uploaded.clear(); host.lab.check(); }
                }
                finally { Arrays.fill(bytes, (byte) 0); }
            }
            host.main.post(() -> { if (host.active()) host.status("Đang liên kết tệp…"); });
            media.settle(client, body, uploaded);
        }, () -> {
            if (body.contentEquals(controls.input.getText())) controls.input.setText("");
            clear();
            host.status("Đã liên kết tệp · mở lại nhóm để tải lịch sử");
        });
    }

    private void cancel() {
        controls.task(() -> {
            while (!uploaded.isEmpty()) {
                media.cancel(uploaded.get(0));
                uploaded.remove(0);
            }
        }, this::clear);
    }

    private void list() {
        var options = new LinkedHashMap<String,Runnable>();
        for (UUID message : host.groupRows) {
            if (host.actions().contains(message))
                options.put("Tin " + message, () -> metadata(message));
        }
        controls.choose(options);
    }

    private void metadata(UUID message) {
        if (!host.actions().contains(message)) return;
        var options = new LinkedHashMap<String,Runnable>();
        controls.task(() -> {
            for (var file : media.metadata(message)) {
                String label = (options.size() + 1) + " · " + file.mime + " · " + file.length + " B";
                options.put(label, () -> download(message, file));
            }
        }, () -> {
            if (!host.actions().contains(message)) return;
            if (options.isEmpty()) host.status("Không có tệp");
            else controls.choose(options);
        });
    }

    private void download(UUID message, LabMedia.File file) {
        if (!host.actions().contains(message)) return;
        controls.task(() -> {
            byte[] verified = media.download(message, file.attachment);
            try {
                if (file.mime.startsWith("image/")) preview(message, verified);
            } finally { Arrays.fill(verified, (byte) 0); }
        }, () -> {
            if (host.actions().contains(message)) host.status("Đã tải và kiểm tra SHA-256 · " + file.length + " B");
        });
    }

    private void preview(UUID message, byte[] verified) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(verified, 0, verified.length, options);
        if (options.outWidth <= 0 || options.outHeight <= 0) return;
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1024)
            options.inSampleSize *= 2;
        var bitmap = BitmapFactory.decodeByteArray(verified, 0, verified.length, options);
        if (bitmap == null) return;
        host.main.post(() -> {
            if (!host.active() || !host.actions().contains(message)) {
                bitmap.recycle();
                return;
            }
            ImageView image = new ImageView(host.activity);
            image.setSaveEnabled(false);
            image.setAdjustViewBounds(true);
            image.setImageBitmap(bitmap);
            controls.dialog = new AlertDialog.Builder(host.activity).setView(image)
                    .setPositiveButton(android.R.string.ok, null).create();
            controls.dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            controls.dialog.setOnDismissListener(d -> image.setImageDrawable(null));
            controls.dialog.show();
        });
    }

    void clear() {
        uploaded.clear();
        selected.clear();
        keys.clear();
        operation = null;
        caption = null;
    }
}
