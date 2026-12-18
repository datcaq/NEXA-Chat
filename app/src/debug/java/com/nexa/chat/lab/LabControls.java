package com.nexa.chat.lab;

import android.Manifest;
import android.content.pm.PackageManager;
import android.view.*;
import android.widget.*;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.activity.result.ActivityResultLauncher;
import androidx.appcompat.app.AlertDialog;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static com.nexa.chat.lab.LabTransport.*;

/** Debug controls only. No automatic recording, location provider, playback or send. */
final class LabControls extends LinearLayout {
    final ChatHost host;
    final LabTyped typed;
    final TextView feedback;
    final EditText input;
    final LabFiles files;
    AlertDialog dialog;
    volatile LabAudio audio;
    AtomicBoolean pressed;
    UUID voice;
    private volatile byte[] draft;

    private synchronized void clearDraft() {
        if (draft != null) Arrays.fill(draft, (byte) 0);
        draft = null;
        voice = null;
    }
    boolean busy;

    LabControls(ChatHost host, EditText input) {
        super(host.activity);
        this.host = host;
        this.input = input;
        typed = new LabTyped(host.lab);
        setSaveFromParentEnabled(false);
        Button menu = new Button(getContext());
        menu.setText("Lab •••");
        menu.setOnClickListener(v -> menu());
        addView(menu);
        feedback = new TextView(getContext());
        feedback.setSaveEnabled(false);
        feedback.setMaxLines(2);
        feedback.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        addView(feedback, new LayoutParams(0, -2, 1));
        files = host.lab.scope.type == Type.GROUP ? new LabFiles(this) : null;
    }

    void menu() {
        if (!host.active()) return;
        Map<String,Runnable> items = new LinkedHashMap<>();
        if (audio != null) {
            if (pressed != null) items.put("Dừng và chuẩn bị gửi", () -> pressed.set(false));
            items.put("Hủy âm thanh", this::cancelAudio);
        } else if (!busy) {
            if (voice == null) items.put("Ghi âm", this::record);
            else {
                items.put("Nghe thử", () -> play(null));
                items.put("Gửi ghi âm", () -> voice(true));
                items.put("Xóa ghi âm", () -> voice(false));
            }
            items.put("Nghe ghi âm", () -> playback(false));
            items.put("Xem vị trí bằng bản đồ…", () -> playback(true));
            items.put("Gửi tọa độ…", this::location);
            if (files != null) files.options(items);
            items.put("Cập nhật", host::refresh);
            if (host.actions().pending() != null)
                items.put("Thử lại trả lời", () -> host.actions().retry());
        }
        choose(items);
    }

    void choose(Map<String,Runnable> options) {
        if (!host.active() || options.isEmpty()) return;
        var actions = new ArrayList<>(options.values());
        dialog = new AlertDialog.Builder(getContext()).setItems(options.keySet().toArray(new String[0]),
                (d, i) -> { if (host.active()) actions.get(i).run(); }).show();
    }

    void task(ChatHost.Work work, Runnable done) {
        if (busy || !host.active()) return;
        busy = true;
        host.status("Đang xử lý…");
        host.run(work, () -> {
            busy = false;
            host.status("Hoàn tất");
            done.run();
        }, () -> {
            busy = false;
            host.status("Không hoàn tất. Kiểm tra quyền và kết nối.");
        });
    }

    ActivityResultLauncher<String> permission;
    void record() {
        if (!host.active() || busy || audio != null || voice != null) return;
        if (host.activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            if (permission != null) return;
            permission = host.activity.getActivityResultRegistry().register("lab-mic-" + UUID.randomUUID(),
                    new ActivityResultContracts.RequestPermission(), granted -> {
                        if (permission != null) permission.unregister();
                        permission = null;
                        if (!host.activity.isDestroyed()) Toast.makeText(getContext(),
                                granted ? "Mở lại chat và chọn Ghi âm" : "Chưa cấp quyền micro",
                                Toast.LENGTH_SHORT).show();
                    });
            permission.launch(Manifest.permission.RECORD_AUDIO);
            return;
        }
        LabAudio session = audio = new LabAudio(typed);
        AtomicBoolean hold = pressed = new AtomicBoolean(true);
        UUID operation = UUID.randomUUID();
        host.status("Đang ghi · Lab để dừng hoặc hủy");
        host.run(() -> {
            byte[] data = session.record(host.activity, hold);
            try {
                synchronized (this) {
                    if (audio == session) draft = data.clone();
                }
            } finally { Arrays.fill(data, (byte) 0); }
        }, () -> {
            if (audio != session) return;
            voice = operation;
            cancelAudio();
            host.status("Đã chuẩn bị · chọn Gửi hoặc Xóa");
        }, () -> { if (audio == session) { cancelAudio(); host.status("Không thể ghi âm"); } });
    }

    private synchronized void cancelAudio() {
        if (voice == null) clearDraft();
        if (audio != null) audio.close();
        audio = null;
        pressed = null;
        host.status("");
    }

    private void voice(boolean send) {
        UUID operation = voice;
        if (!send) {
            clearDraft();
            host.status("");
            return;
        }
        task(() -> {
            typed.stage(operation, draft);
            typed.sendVoice(operation);
        }, this::clearDraft);
    }

    private void play(UUID message) {
        LabAudio playing = audio = new LabAudio(typed);
        host.status("Đang phát");
        host.run(() -> {
            if (message == null) playing.preview(draft);
            else playing.play(message);
        }, () -> {
            if (audio == playing) cancelAudio();
        }, () -> {
            if (audio == playing) { cancelAudio(); host.status("Không thể phát"); }
        });
    }

    private void map(UUID message) {
        String[] uri = new String[1];
        task(() -> uri[0] = typed.mapUri(message), () -> {
            if (!host.active()) return;
            try {
                host.activity.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(uri[0])));
            } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                host.status("Không mở được bản đồ");
            }
        });
    }

    private void playback(boolean location) {
        Map<String,Runnable> options = new LinkedHashMap<>();
        task(() -> {
            for (var element : host.lab.result(host.lab.route("typed"), 200).getAsJsonArray()) {
                var entry = element.getAsJsonObject();
                if (!(location ? "LOCATION" : "VOICE").equals(string(entry, "kind"))) continue;
                UUID message = id(entry, "id");
                options.put((location ? "Mở bản đồ #" : "Ghi âm #") + decimal(entry, "sequence"),
                        () -> { if (location) map(message); else play(message); });
            }
        }, () -> {
            if (options.isEmpty()) host.status(location ? "Chưa có vị trí" : "Chưa có ghi âm trong trang gần nhất");
            else choose(options);
        });
    }

    private EditText field(LinearLayout parent, String hint) {
        EditText field = new EditText(getContext());
        field.setHint(hint);
        field.setSaveEnabled(false);
        field.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
        field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
        parent.addView(field);
        return field;
    }

    void location() {
        LinearLayout form = new LinearLayout(getContext());
        form.setOrientation(VERTICAL);
        var lat = field(form, "Vĩ độ");
        var lon = field(form, "Kinh độ");
        var accuracy = field(form, "Độ chính xác (m), tùy chọn");
        dialog = new AlertDialog.Builder(getContext()).setTitle("Chia sẻ tọa độ một lần với chat này?")
                .setView(form).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Đồng ý và gửi", (d, which) -> {
                    if (!host.active()) return;
                    try {
                        double x = Double.parseDouble(lat.getText().toString());
                        double y = Double.parseDouble(lon.getText().toString());
                        Double a = accuracy.length() == 0 ? null : Double.valueOf(accuracy.getText().toString());
                        AtomicBoolean consent = new AtomicBoolean(true);
                        task(() -> typed.sendLocation(x, y, a, () -> consent.getAndSet(false)), () -> {});
                    } catch (NumberFormatException invalid) { host.status("Tọa độ không hợp lệ"); }
                }).show();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d -> { lat.setText(""); lon.setText(""); accuracy.setText(""); });
    }

    void dispose() {
        if (dialog != null) dialog.dismiss();
        cancelAudio();
        clearDraft();
        feedback.setText("");
        setVisibility(GONE);
        if (files != null) files.dispose();
    }
}
