package com.nexa.chat.feature.home;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.view.View;
import android.widget.*;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.QRCodeWriter;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;
import com.nexa.chat.R;
import com.nexa.chat.ui.QuickData;
import java.util.function.BooleanSupplier;

final class QuickActions {
    private final HomeFragment home;
    private final ActivityResultLauncher<ScanOptions> camera;
    private final ActivityResultLauncher<String> gallery;
    BooleanSupplier current = () -> false;
    private AlertDialog dialog;
    private boolean waiting;
    private int ticket;

    QuickActions(HomeFragment host) {
        home = host;
        camera = home.registerForActivityResult(new ScanContract(), result -> {
            if (!waiting) return;
            waiting = false;
            if (result.getContents() != null) receive(result.getContents(), ticket);
        });
        gallery = home.registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
            if (!waiting) return;
            waiting = false;
            if (uri == null || !active()) return;
            int expected = ticket;
            var resolver = home.requireContext().getContentResolver();
            var main = new android.os.Handler(android.os.Looper.getMainLooper());
            new Thread(() -> {
                String value = decode(resolver, uri);
                main.post(() -> receive(value, expected));
            }, "qr-decode").start();
        });
    }

    private boolean active() {
        return home.getView() != null && home.isAdded() && current.getAsBoolean();
    }

    void clear() {
        ticket++;
        waiting = false;
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    void position(View root) {
        boolean landscape = root.getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout line = root.findViewById(R.id.quick_search_line);
        LinearLayout target = landscape && line != null ? line
                : (LinearLayout) root.findViewById(R.id.home_tab_title).getParent();
        for (int id : new int[]{R.id.quick_scan, R.id.quick_plus}) {
            View button = root.findViewById(id);
            if (button.getParent() == target) continue;
            ((LinearLayout) button.getParent()).removeView(button);
            target.addView(button);
        }
    }

    void render(View root, boolean inbox, boolean contacts, Runnable create) {
        clear();
        View plus = root.findViewById(R.id.quick_plus);
        View scan = root.findViewById(R.id.quick_scan);
        plus.setVisibility(inbox && contacts && active() ? View.VISIBLE : View.GONE);
        scan.setVisibility(plus.getVisibility());
        plus.setOnClickListener(v -> {
            if (!active()) return;
            var popup = new PopupMenu(v.getContext(), v);
            for (int id : new int[]{R.string.quick_add, R.string.quick_group, R.string.quick_my, R.string.quick_new}) {
                if (id != R.string.quick_group || create != null)
                    popup.getMenu().add(0, id, 0, id);
            }
            popup.setOnMenuItemClickListener(item -> {
                if (!active() || !v.isShown()) return true;
                int id = item.getItemId();
                if (id == R.string.quick_group && create != null) create.run();
                else if (id == R.string.quick_my) personal();
                else contacts(null, id == R.string.quick_new);
                return true;
            });
            popup.show();
        });
        scan.setOnClickListener(v -> {
            if (!active()) return;
            var ctx = v.getContext();
            dialog = new AlertDialog.Builder(ctx).setTitle(R.string.quick_scan)
                    .setItems(new String[]{ctx.getString(R.string.quick_camera),
                            ctx.getString(R.string.quick_photo), ctx.getString(R.string.quick_my)}, (d, index) -> {
                        if (!active()) return;
                        if (index == 2) { personal(); return; }
                        ticket++;
                        waiting = true;
                        try {
                            if (index == 0) camera.launch(new ScanOptions()
                                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                    .setPrompt(ctx.getString(R.string.quick_scan))
                                    .setOrientationLocked(false).setBeepEnabled(false));
                            else gallery.launch("image/*");
                        } catch (android.content.ActivityNotFoundException | SecurityException ex) {
                            waiting = false;
                            Toast.makeText(ctx, R.string.quick_unavailable, Toast.LENGTH_SHORT).show();
                        }
                    }).show();
        });
    }

    private void receive(String raw, int expected) {
        if (expected != ticket || !active()) return;
        String number = QuickData.phone(raw);
        if (number != null) contacts(number, false);
        else Toast.makeText(home.requireContext(), R.string.quick_invalid, Toast.LENGTH_LONG).show();
    }

    private void contacts(String phone, boolean friends) {
        var root = home.requireView();
        BottomNavigationView nav = root.findViewById(R.id.home_navigation);
        nav.setSelectedItemId(R.id.home_tab_contacts);
        root.post(() -> {
            if (!active() || home.getView() != root || nav.getSelectedItemId() != R.id.home_tab_contacts) return;
            EditText field = root.findViewById(R.id.contacts_phone);
            if (field == null) return;
            if (phone != null) field.setText(phone);
            View target = friends ? root.findViewById(R.id.contacts_friend_status) : field;
            if (friends) Toast.makeText(root.getContext(), R.string.quick_choose, Toast.LENGTH_SHORT).show();
            else field.requestFocus();
            if (target != null) {
                ScrollView scroll = root.findViewById(R.id.contacts_screen);
                if (scroll != null) {
                    var bounds = new android.graphics.Rect();
                    target.getDrawingRect(bounds);
                    scroll.offsetDescendantRectToMyCoords(target, bounds);
                    scroll.scrollTo(0, friends ? Math.max(0, bounds.top - target.getHeight() * 2) : 0);
                }
            }
        });
    }

    private void personal() {
        var ctx = home.requireContext();
        var input = new EditText(ctx);
        input.setSaveEnabled(false);
        input.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
        dialog = new AlertDialog.Builder(ctx).setTitle(R.string.quick_my).setMessage(R.string.quick_note)
                .setView(input).setPositiveButton(R.string.quick_show, null)
                .setNegativeButton(android.R.string.cancel, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!active()) return;
            String phone = QuickData.phone(input.getText().toString().trim());
            if (phone == null) { input.setError(ctx.getString(R.string.quick_invalid)); return; }
            try {
                var bits = new QRCodeWriter().encode("tel:" + phone, BarcodeFormat.QR_CODE, 600, 600);
                var bitmap = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888);
                int[] pixels = new int[600 * 600];
                for (int i = 0; i < pixels.length; i++)
                    pixels[i] = bits.get(i % 600, i / 600) ? 0xff201852 : 0xffffffff;
                bitmap.setPixels(pixels, 0, 600, 0, 0, 600, 600);
                var image = new ImageView(ctx);
                image.setImageBitmap(bitmap);
                image.setAdjustViewBounds(true);
                image.setContentDescription(phone);
                dialog.dismiss();
                dialog = new AlertDialog.Builder(ctx).setTitle(phone).setView(image)
                        .setPositiveButton(android.R.string.ok, null).show();
            } catch (WriterException ex) { input.setError(ctx.getString(R.string.quick_invalid)); }
        });
    }

    private static String decode(android.content.ContentResolver resolver, Uri uri) {
        if (!"content".equals(uri.getScheme())) return null;
        try {
            var opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            try (var stream = resolver.openInputStream(uri)) { BitmapFactory.decodeStream(stream, null, opts); }
            int size = Math.max(opts.outWidth, opts.outHeight);
            if (size <= 0 || size > 24000) return null;
            while (size / Math.max(1, opts.inSampleSize) > 1600)
                opts.inSampleSize = 2 * Math.max(1, opts.inSampleSize);
            opts.inJustDecodeBounds = false;
            Bitmap bitmap;
            try (var stream = resolver.openInputStream(uri)) { bitmap = BitmapFactory.decodeStream(stream, null, opts); }
            if (bitmap == null) return null;
            int w = bitmap.getWidth(), h = bitmap.getHeight();
            int[] data = new int[w * h];
            bitmap.getPixels(data, 0, w, 0, 0, w, h);
            bitmap.recycle();
            return new QRCodeReader().decode(new BinaryBitmap(
                    new HybridBinarizer(new RGBLuminanceSource(w, h, data)))).getText();
        } catch (java.io.IOException | RuntimeException | ReaderException ignored) { return null; }
    }
}
