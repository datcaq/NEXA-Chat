package com.nexa.chat.lab;

import android.net.Uri;
import android.widget.*;
import com.nexa.chat.R;
import com.nexa.chat.ui.ConversationScreen;
import com.nexa.chat.ui.MessageColumn;
import com.nexa.chat.feature.messaging.realtime.ConversationImages;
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

        Selection(ChatHost host, boolean photos) {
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
            try { launcher.launch(photos ? new String[]{"image/jpeg","image/png"} : new String[]{"image/jpeg","image/png","video/mp4","application/pdf"}); }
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
        if (!selected.isEmpty()) controls.feedback.setText(selected.size() + " tệp · chú thích tùy chọn");
    }

    void options(Map<String,Runnable> menu) {
        if (selected.isEmpty()) menu.put("Chọn 1–8 tệp", () -> new Selection(host, false));
        else {
            menu.put(caption == null ? "Gửi tệp · " + (controls.input.getText().toString().trim().isEmpty() ? "📎" : "kèm chú thích") : "Thử lại cùng thao tác", this::send);
            menu.put("Hủy tệp", this::cancel);
        }
        if (images != null) menu.put(host.activity.getString(R.string.chat_media), this::gallery);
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
            caption = text.trim().isEmpty() ? "📎" : text;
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

    private ConversationImages images;
    private ConversationScreen screen;
    private final Map<UUID, List<ConversationImages.Entry>> rows = new LinkedHashMap<>();
    private final Map<UUID, TextView> bound = new HashMap<>();
    private final List<android.view.View> shortcuts = new ArrayList<>();

    void mount(ConversationScreen screen, LinearLayout composer) {
        this.screen = screen;
        images = new ConversationImages(host.activity, screen, host.lab::current);
        screen.gallery(this::gallery);
        for (boolean photos : new boolean[]{true, false}) {
            var icon = ConversationScreen.icon(host.activity, photos ? R.drawable.nx_photo : R.drawable.nx_plus,
                    photos ? R.string.inbox_photo : R.string.messaging_media_add);
            composer.addView(icon, 0);
            shortcuts.add(icon);
            icon.setOnClickListener(v -> {
                if (!host.active() || controls.busy || controls.audio != null) return;
                if (selected.isEmpty()) new Selection(host, photos);
                else controls.menu();
            });
        }
    }

    void bind(UUID message, TextView bubble, Runnable observed) {
        if (images == null || bubble == null || !(bubble.getParent() instanceof MessageColumn)) return;
        MessageColumn column = (MessageColumn) bubble.getParent();
        // A new HISTORY batch detaches the previous column children.
        if (!bound.isEmpty() && bound.values().iterator().next().getParent() != column) {
            bound.clear();
            rows.clear();
        }
        bound.put(message, bubble);
        rows.putIfAbsent(message, Collections.emptyList());
        // Publish the TV1 bubble batch first. The server alone identifies linked media.
        column.post(() -> {
            if (!owns(message, bubble, column)) return;
            host.io.execute(() -> {
                try {
                    List<LabMedia.File> metadata = media.metadata(message);
                    host.main.post(() -> {
                        if (!owns(message, bubble, column)) return;
                        var entries = new ArrayList<ConversationImages.Entry>();
                        int[] remaining = {1 + metadata.size()};
                        Runnable visible = () -> {
                            if (owns(message, bubble, column) && --remaining[0] == 0) observed.run();
                        };
                        column.observeBubble(bubble, visible);
                        int index = column.indexOfChild(bubble) + 1;
                        for (var file : metadata) {
                            var item = entry(message, file);
                            entries.add(item);
                            var stub = new TextView(host.activity);
                            stub.setText(item.label());
                            stub.setMinHeight(Math.round(48 * stub.getResources().getDisplayMetrics().density));
                            column.addView(stub, index++, new LinearLayout.LayoutParams(
                                    (LinearLayout.LayoutParams) bubble.getLayoutParams()));
                            if (file.mime.startsWith("image/")) images.inline(column, stub, item, visible);
                            else {
                                stub.setOnClickListener(v -> save(message, file));
                                column.observeBubble(stub, visible);
                            }
                        }
                        rows.put(message, entries);
                        column.invalidate();
                    });
                } catch (IOException | RuntimeException rejected) {
                    host.main.post(() -> {
                        if (owns(message, bubble, column)) rows.remove(message);
                    });
                }
            });
        });
    }

    private boolean owns(UUID message, TextView bubble, MessageColumn column) {
        return host.active() && bound.get(message) == bubble && bubble.getParent() == column
                && host.actions().contains(message);
    }

    private ConversationImages.Entry entry(UUID message, LabMedia.File file) {
        String name = file.mime + " · " + android.text.format.Formatter.formatShortFileSize(host.activity, file.length);
        return new ConversationImages.Entry(file.attachment, file.mime, name, callback -> {
            if (!host.active() || !host.actions().contains(message)) return;
            host.io.execute(() -> {
                byte[] data;
                try { data = media.download(message, file.attachment); }
                catch (IOException | RuntimeException denied) { data = null; }
                callback.accept(data);
            });
        }, () -> save(message, file));
    }

    private void gallery() {
        if (!host.active() || images == null) return;
        List<ConversationImages.Entry> visible = new ArrayList<>();
        for (var row : rows.entrySet()) {
            if (host.actions().contains(row.getKey())) visible.addAll(row.getValue());
        }
        if (visible.isEmpty()) Toast.makeText(host.activity, "Chưa có tệp", Toast.LENGTH_SHORT).show();
        else images.showGallery(visible);
    }

    private void save(UUID message, LabMedia.File file) {
        if (!host.active() || !host.actions().contains(message)) return;
        if (android.os.Build.VERSION.SDK_INT < 29) {
            host.status("Lưu tệp nhóm cần Android 10 trở lên");
            return;
        }
        controls.task(() -> {
            byte[] bytes = media.download(message, file.attachment);
            var resolver = host.activity.getContentResolver();
            Uri uri = null;
            try {
                String ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(file.mime);
                var values = new android.content.ContentValues();
                values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "NEXA-" + UUID.randomUUID() + "." + ext);
                values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, file.mime);
                values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
                host.lab.check();
                uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new IOException();
                try (var output = resolver.openOutputStream(uri, "w")) {
                    if (output == null) throw new IOException();
                    output.write(bytes);
                }
                values.clear();
                values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
                host.lab.check();
                if (resolver.update(uri, values, null, null) != 1) throw new IOException();
                uri = null;
            } finally {
                Arrays.fill(bytes, (byte) 0);
                if (uri != null) resolver.delete(uri, null, null);
            }
        }, () -> Toast.makeText(host.activity, R.string.messaging_attachment_saved, Toast.LENGTH_SHORT).show());
    }

    void dispose() {
        clear();
        if (screen != null) screen.gallery(null);
        if (images != null) images.close();
        for (var icon : shortcuts) icon.setVisibility(android.view.View.GONE);
        rows.clear();
        bound.clear();
    }

    void clear() {
        uploaded.clear();
        selected.clear();
        keys.clear();
        operation = null;
        caption = null;
    }
}
