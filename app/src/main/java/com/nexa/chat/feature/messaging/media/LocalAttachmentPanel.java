package com.nexa.chat.feature.messaging.media;

import android.content.ActivityNotFoundException;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import com.nexa.chat.R;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;

/** Local-only attachment picker and preview owned by one authenticated dialog. */
public final class LocalAttachmentPanel extends LinearLayout
        implements DefaultLifecycleObserver, AutoCloseable {
    private final AppCompatActivity host;
    private final LocalAttachmentSelection<LocalAttachmentReader.Result> selection;
    private final ActivityResultLauncher<PickVisualMediaRequest> visual;
    private final ActivityResultLauncher<String[]> document;
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private final Button add;
    private final Button remove;
    private final ImageView preview;
    private final TextView summary;
    private BottomSheetDialog chooser;
    private LocalAttachment.Kind picking;
    private CancellationSignal cancellation;
    private Future<?> task;
    private boolean closed;
    private boolean frozen;

    /** Capture the selected URI on UI. Open the provider stream only on the transfer worker. */
    public MediaTransferClient.Source freezeSelection() {
        var result = selection.selected();
        if (closed || frozen || picking != null || result == null) return null;
        var resolver = host.getContentResolver();
        frozen = true;
        render();
        return client -> {
            var file = result.metadata;
            file.requireUploadable();
            var input = resolver.openInputStream(result.uri);
            if (input == null) throw new IOException("Attachment unavailable");
            return client.prepareBound(AttachmentMetadata.Kind.valueOf(file.kind.name()),
                    file.mime, file.name, input);
        };
    }

    interface GroupSource { void prepare(GroupMediaTransfer transfer) throws IOException; }

    GroupSource freezeGroupSelection(long reservation) {
        var result = selection.selected();
        if (closed || frozen || picking != null || result == null) return null;
        var resolver = host.getContentResolver();
        frozen = true;
        render();
        return transfer -> {
            var file = result.metadata;
            transfer.prepare(reservation, AttachmentMetadata.Kind.valueOf(file.kind.name()),
                    file.mime, file.name, file.size, resolver.openInputStream(result.uri));
        };
    }

    public void releaseSelection(boolean discard) {
        if (closed) return;
        frozen = false;
        if (discard) {
            cancelPreparation();
            selection.cancel();
        }
        render();
    }

    public LocalAttachmentPanel(AppCompatActivity host, BooleanSupplier currentScope) {
        super(host);
        this.host = host;
        selection = new LocalAttachmentSelection<>(currentScope);
        setOrientation(VERTICAL);

        // This dialog can be opened after Activity STARTED, so use an explicit registration lifetime.
        var registry = host.getActivityResultRegistry();
        String key = "direct-local-media-" + UUID.randomUUID();
        visual = registry.register(key + "-visual", new ActivityResultContracts.PickVisualMedia(),
                this::picked);
        document = registry.register(key + "-file", new ActivityResultContracts.OpenDocument(),
                this::picked);

        add = new Button(host);
        com.nexa.chat.ui.ChatStyle.action(add, R.drawable.nx_plus, false);
        add.setText(R.string.messaging_media_add);
        add.setOnClickListener(ignored -> choose());
        summary = new TextView(host);
        summary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        preview = new ImageView(host);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        remove = new Button(host);
        remove.setText(R.string.messaging_media_remove);
        remove.setOnClickListener(ignored -> {
            cancelPreparation();
            selection.cancel();
            render();
        });

        addView(add);
        addView(summary);
        int height = Math.round(80 * getResources().getDisplayMetrics().density);
        addView(preview, new LayoutParams(LayoutParams.MATCH_PARENT, height));
        addView(remove);
        host.getLifecycle().addObserver(this);
        render();
    }

    private Runnable selectionListener;

    public void inline(Runnable listener) {
        add.setVisibility(GONE);
        selectionListener = listener;
        int gap = getResources().getDimensionPixelSize(R.dimen.nx_8);
        setOrientation(HORIZONTAL);
        setGravity(android.view.Gravity.CENTER_VERTICAL);
        removeView(preview);
        addView(preview, 0, new LayoutParams(6 * gap, 6 * gap));
        summary.setLayoutParams(new LayoutParams(0, -2, 1));
        summary.setPadding(gap, 0, gap, 0);
        summary.setTextAppearance(R.style.NexaCaption);
        remove.setContentDescription(host.getString(R.string.messaging_media_remove));
        remove.setText("\u00D7");
        remove.setTextSize(24);
        remove.setTextColor(host.getColor(R.color.home_text));
        remove.setBackgroundResource(R.drawable.nx_circle);
        remove.setBackgroundTintList(null);
        remove.setPadding(0,0,0,0);
        remove.setLayoutParams(new LayoutParams(6 * gap, 6 * gap));
        summary.setMaxLines(3);
        summary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        render();
    }

    public boolean hasSelection() { return selection.selected() != null; }

    public void cameraResult(Uri uri) {
        if (selection.active() && uri != null && !closed && !frozen && picking == null && add.isEnabled())
            prepare(uri, LocalAttachment.Kind.IMAGE);
    }
    public void file() {
        if (!closed && !frozen && chooser == null && add.isEnabled()) launch(LocalAttachment.Kind.FILE);
    }
    public void video() {
        if (!closed && !frozen && chooser == null && add.isEnabled()) launch(LocalAttachment.Kind.VIDEO);
    }

    public void photo() {
        if (!closed && !frozen && chooser == null && add.isEnabled()) launch(LocalAttachment.Kind.IMAGE);
    }

    public void choose() {
        if (!selection.active() || picking != null) return;
        if (chooser != null || frozen) return;
        var ime = host.getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (ime != null) ime.hideSoftInputFromWindow(add.getWindowToken(), 0);
        var panel = com.nexa.chat.ui.AttachmentChoices.panel(host, index -> {
            if (chooser == null || !chooser.isShowing() || frozen || closed) return;
            chooser.dismiss();
            launch(LocalAttachment.Kind.values()[index]);
        });
        chooser = new BottomSheetDialog(host);
        chooser.setContentView(panel);
        chooser.setOnDismissListener(ignored -> chooser = null);
        chooser.show();
    }

    private void launch(LocalAttachment.Kind kind) {
        if (!selection.active() || picking != null) return;
        picking = kind;
        render();
        try {
            if (kind == LocalAttachment.Kind.FILE) {
                document.launch(new String[]{"image/png","image/jpeg","video/mp4","application/pdf"});
            } else {
                var filter = kind == LocalAttachment.Kind.IMAGE
                        ? ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE
                        : ActivityResultContracts.PickVisualMedia.VideoOnly.INSTANCE;
                try {
                    visual.launch(new PickVisualMediaRequest.Builder().setMediaType(filter).build());
                } catch (ActivityNotFoundException | SecurityException missing) {
                    document.launch(kind == LocalAttachment.Kind.IMAGE
                            ? new String[]{"image/jpeg", "image/png"} : new String[]{"video/mp4"});
                }
            }
        } catch (ActivityNotFoundException | IllegalStateException | SecurityException unavailable) {
            picking = null;
            selection.finish(selection.begin(), null);
            render();
        }
    }

    private void picked(Uri uri) {
        var kind = picking;
        picking = null;
        if (!selection.active()) {
            close();
            return;
        }
        if (uri != null && kind != null) {
            prepare(uri, kind);
        } else {
            render(); // Picker cancellation preserves a previous selection, if any.
        }
    }

    private void prepare(Uri uri, LocalAttachment.Kind kind) {
        cancelPreparation();
        long request = selection.begin();
        if (request < 0) return;
        render();

        var signal = new CancellationSignal();
        cancellation = signal;
        var resolver = host.getApplicationContext().getContentResolver();
        var main = new Handler(Looper.getMainLooper());
        var target = new WeakReference<>(this);
        boolean strict = com.nexa.chat.BuildConfig.STAGE_MEDIA;
        task = reader.submit(() -> {
            LocalAttachmentReader.Result result;
            try {
                result = LocalAttachmentReader.read(resolver, uri, kind, signal);
                if (strict) result.metadata.requireUploadable();
            } catch (IOException | RuntimeException unavailable) {
                result = null;
            }
            var prepared = result;
            main.post(() -> {
                var panel = target.get();
                if (panel != null) panel.prepared(request, prepared);
            });
        });
    }

    private void prepared(long request, LocalAttachmentReader.Result result) {
        if (!selection.active()) {
            close();
            return;
        }
        if (!selection.finish(request, result)) return;
        task = null;
        cancellation = null;
        render();
    }

    private void render() {
        remove.setEnabled(!frozen);
        add.setEnabled(!frozen && selection.active() && picking == null
                && selection.status() != LocalAttachmentSelection.Status.PREPARING);
        var result = selection.selected();
        if (selectionListener != null) selectionListener.run();
        Bitmap bitmap = result == null ? null : result.thumbnail;
        preview.setImageBitmap(bitmap);
        preview.setVisibility(bitmap == null ? GONE : VISIBLE);
        preview.setContentDescription(bitmap == null ? null : host.getText(
                result.metadata.kind == LocalAttachment.Kind.VIDEO
                        ? R.string.messaging_media_video_preview : R.string.messaging_media_image_preview));
        var status = selection.status();
        summary.setVisibility(status == LocalAttachmentSelection.Status.CANCELLED ? GONE : VISIBLE);
        remove.setVisibility(status == LocalAttachmentSelection.Status.CANCELLED ? GONE : VISIBLE);
        switch (status) {
            case PREPARING: summary.setText(R.string.messaging_media_preparing); break;
            case FAILED: summary.setText(R.string.messaging_media_error); break;
            case SELECTED: renderMetadata(result); break;
            case CANCELLED: summary.setText(""); break;
        }
    }

    private void renderMetadata(LocalAttachmentReader.Result result) {
        var metadata = result.metadata;
        String name = metadata.name.isEmpty() ? host.getString(R.string.messaging_media_unnamed) : metadata.name;
        String size = metadata.size == null ? host.getString(R.string.messaging_media_unknown_size)
                : Formatter.formatShortFileSize(host, metadata.size);
        String type = metadata.mime == null ? host.getString(R.string.messaging_media_unknown_type) : metadata.mime;
        String details = host.getString(R.string.messaging_media_selected, name, size, type);
        if (metadata.kind != LocalAttachment.Kind.FILE && result.thumbnail == null) {
            details += "\n" + host.getString(R.string.messaging_media_preview_unavailable);
        }
        summary.setText(details);
    }

    private void cancelPreparation() {
        if (task != null) task.cancel(true);
        if (cancellation != null) cancellation.cancel();
        task = null;
        cancellation = null;
    }

    @Override public void onDestroy(LifecycleOwner owner) { close(); }

    @Override public void close() {
        if (closed) return;
        closed = true;
        selectionListener = null;
        selection.close();
        picking = null;
        cancelPreparation();
        reader.shutdownNow();
        visual.unregister();
        document.unregister();
        if (chooser != null) chooser.dismiss();
        host.getLifecycle().removeObserver(this);
        render();
    }
}
