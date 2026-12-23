package com.nexa.chat.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.MediaStore;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import com.nexa.chat.R;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Consumer;

/** Camera results stay private to this composer. Sending always uses the ordinary preview. */
final class ConversationCamera implements AutoCloseable {
    private final AppCompatActivity host;
    private final ActivityResultLauncher<Uri> camera;
    private final ActivityResultLauncher<String> permission;
    private final ArrayList<File> files = new ArrayList<>();
    private Uri pending;
    private boolean closed;

    static boolean supported(AppCompatActivity host) {
        return new Intent(MediaStore.ACTION_IMAGE_CAPTURE).resolveActivity(host.getPackageManager()) != null;
    }

    ConversationCamera(AppCompatActivity host, Consumer<Uri> selected) {
        this.host = host;
        var registry = host.getActivityResultRegistry();
        String key = UUID.randomUUID().toString();
        camera = registry.register(key, new ActivityResultContracts.TakePicture(), ok -> {
            Uri uri = retire();
            if (!closed && ok && uri != null) selected.accept(uri);
        });
        permission = registry.register(key+"permission",new ActivityResultContracts.RequestPermission(),
                allowed -> { if (!closed && allowed) launch(); else if (!closed) unavailable(); });
    }

    void take() {
        if (closed || pending != null) return;
        try {
            String[] declared = host.getPackageManager().getPackageInfo(host.getPackageName(),
                    PackageManager.GET_PERMISSIONS).requestedPermissions;
            if (declared != null && java.util.Arrays.asList(declared).contains(Manifest.permission.CAMERA)
                    && host.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                permission.launch(Manifest.permission.CAMERA);
            } else launch();
        } catch (PackageManager.NameNotFoundException | RuntimeException error) { unavailable(); }
    }

    private void launch() {
        if (closed || pending != null || host.isFinishing() || host.isDestroyed()) return;
        try {
            var folder = new File(host.getCacheDir(),"conversation-capture");
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException();
            var file = File.createTempFile("NEXA-", ".jpg", folder);
            files.add(file);
            pending = FileProvider.getUriForFile(host,host.getPackageName()+".conversationcapture",file);
            camera.launch(pending);
        } catch (IOException | RuntimeException failure) { retire(); unavailable(); }
    }

    private Uri retire() {
        Uri uri = pending;
        pending = null;
        if (uri != null) host.revokeUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        return uri;
    }
    private void unavailable() { Toast.makeText(host,R.string.media_unavailable,Toast.LENGTH_SHORT).show(); }

    @Override public void close() {
        closed = true;
        retire();
        camera.unregister();
        permission.unregister();
        for (File file : files) file.delete();
        files.clear();
    }
}
