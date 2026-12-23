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
import com.journeyapps.barcodescanner.BarcodeView;

import com.nexa.chat.R;
import com.nexa.chat.ui.QuickData;
import java.util.function.BooleanSupplier;

final class QuickActions {
    private final HomeFragment home;
    private final ActivityResultLauncher<String> camera;
    private final ActivityResultLauncher<String> gallery;
    com.nexa.chat.feature.messaging.v4.QrInvitationAdapter invitations;
    BooleanSupplier current = () -> false;
    private AlertDialog dialog;
    private PopupWindow popup;
    private View plusButton, scanButton;
    com.nexa.chat.feature.messaging.v4.Package2Ports.Identity issuer;
    com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope issuerScope;
    private boolean issuing;
    private AlertDialog identityWindow;
    private volatile int identityRequest;
    private boolean waiting;
    private int ticket;

    QuickActions(HomeFragment host) {
        home = host;
        camera = home.registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (!waiting || !active()) return;
            waiting = false;
            if (granted) {
                // Permission results can arrive between onStart and onResume.
                pendingCamera = ticket;
                resume();
            }
            else Toast.makeText(home.requireContext(), R.string.quick_denied, Toast.LENGTH_LONG).show();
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

    private android.app.Dialog scanner;
    private int pendingCamera = -1;

    void resume() {
        if (pendingCamera == ticket && home.isResumed() && active()) {
            pendingCamera = -1;
            startCamera();
        }
    }
    void retirePersonal() { discardIdentity(); }

    private void discardIdentity() {
        identityRequest++;
        issuing = false;
        if (identityWindow != null) identityWindow.dismiss();
        identityWindow = null;
    }

    private boolean mayIssue() {
        return issuer != null && issuerScope != null && invitations != null
                && active() && home.isResumed() && invitations.availableFor(issuerScope);
    }

    private void showIdentityProgress() {
        identityWindow = new AlertDialog.Builder(home.requireContext())
                .setTitle(R.string.quick_my).setMessage(R.string.messaging_loading)
                .setOnCancelListener(d -> discardIdentity()).show();
    }

    private void revokeIdentity() {
        if (!mayIssue() || issuing) return;
        discardIdentity();
        int request = identityRequest;
        var source = issuer;
        var scope = issuerScope;
        issuing = true;
        showIdentityProgress();
        var main = new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable failure = () -> {
            if (request != identityRequest || !issuing) return;
            discardIdentity();
            if (mayIssue()) Toast.makeText(home.requireContext(), R.string.quick_unavailable, Toast.LENGTH_LONG).show();
        };
        main.postDelayed(failure, 15000);
        HomeFragment.identityTasks().execute(() -> {
            if (request != identityRequest) return;
            try {
                source.revoke(scope);
                main.post(() -> {
                    main.removeCallbacks(failure);
                    if (request != identityRequest || !issuing) return;
                    discardIdentity();
                    if (mayIssue()) Toast.makeText(home.requireContext(), R.string.privacy_confirmed, Toast.LENGTH_SHORT).show();
                });
            } catch (RuntimeException unavailable) { main.post(failure); }
        });
    }

    private void issueIdentity() {
        if (!mayIssue() || issuing) return;
        discardIdentity();
        issuing = true;
        showIdentityProgress();
        int request = identityRequest;
        var source = issuer;
        var scope = issuerScope;
        var main = new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable failure = () -> {
            if (identityRequest != request || !issuing) return;
            discardIdentity();
            if (mayIssue()) Toast.makeText(home.requireContext(), R.string.quick_unavailable, Toast.LENGTH_LONG).show();
        };
        main.postDelayed(failure, 15000);
        HomeFragment.identityTasks().execute(() -> {
            if (request != identityRequest) return;
            try {
                source.issue(scope, (opaque, expiry) -> {
                    try {
                        var pixels = IdentityQr.render(opaque, expiry, System.currentTimeMillis());
                        Bitmap bitmap = Bitmap.createBitmap(pixels.getWidth(),pixels.getHeight(),Bitmap.Config.RGB_565);
                        int[] row = new int[pixels.getWidth()];
                        for (int y=0; y<pixels.getHeight(); y++) {
                            for (int x=0; x<row.length; x++) row[x]=pixels.get(x,y)?0xff000000:0xffffffff;
                            bitmap.setPixels(row,0,row.length,0,y,row.length,1);
                        }
                        pixels.clear();
                        main.post(() -> {
                            main.removeCallbacks(failure);
                            if (request != identityRequest || !issuing || !mayIssue()
                                    || expiry <= System.currentTimeMillis()) {
                                bitmap.recycle();
                                failure.run();
                                return;
                            }
                            issuing = false;
                            if (identityWindow != null) identityWindow.dismiss();
                            var image = new ImageView(home.requireContext());
                            image.setSaveEnabled(false);
                            image.setAdjustViewBounds(true);
                            image.setImageBitmap(bitmap);
                            image.setContentDescription(home.getString(R.string.quick_my));
                            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                            var panel = new android.widget.LinearLayout(home.requireContext());
                            panel.setOrientation(android.widget.LinearLayout.VERTICAL);
                            panel.addView(image,new android.widget.LinearLayout.LayoutParams(-1,-2,1f));
                            var countdown = new android.widget.TextView(home.requireContext());
                            countdown.setGravity(android.view.Gravity.CENTER);
                            countdown.setSaveEnabled(false);
                            countdown.setPadding(0,12,0,12);
                            panel.addView(countdown);
                            var window = new AlertDialog.Builder(home.requireContext())
                                    .setTitle(R.string.quick_my).setView(panel)
                                    .setPositiveButton(R.string.messaging_reload,(d,i)->issueIdentity())
                                    .setNeutralButton(R.string.group_qr_revoke,(d,i)->revokeIdentity())
                                    .setNegativeButton(android.R.string.cancel,null).create();
                            identityWindow = window;
                            window.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                            Runnable retire = new Runnable() {
                                @Override public void run() {
                                    if (identityWindow != window || !window.isShowing()) return;
                                    long left = expiry - System.currentTimeMillis();
                                    if (left <= 0 || request != identityRequest || !mayIssue()) window.dismiss();
                                    else {
                                        countdown.setText(android.text.format.DateUtils.formatElapsedTime(
                                                1 + (left - 1) / 1000));
                                        main.postDelayed(this, Math.min(left, 1000));
                                    }
                                }
                            };
                            window.setOnDismissListener(d -> {
                                main.removeCallbacks(retire);
                                image.setImageDrawable(null);
                                if (identityWindow == window) identityWindow = null;
                            });
                            window.show();
                            retire.run();
                        });
                    } catch (Exception invalid) { main.post(failure); }
                });
            } catch (RuntimeException unavailable) { main.post(failure); }
        });
    }

    void pause() {
        clearGroup();
        discardIdentity();
        pendingCamera = -1;
        if (popup != null) popup.dismiss();
        stopCamera();
    }

    void stopCamera() {
        if (scanner != null) scanner.dismiss();
        scanner = null;
    }

    private void startCamera() {
        if (!active() || !home.isResumed() || scanner != null) return;
        var ctx = home.requireContext();
        int owner = ticket;
        var window = new android.app.Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        var frame = new FrameLayout(ctx);
        var preview = new BarcodeView(ctx);
        preview.setDecoderFactory(new com.journeyapps.barcodescanner.DefaultDecoderFactory(
                java.util.Collections.singleton(BarcodeFormat.QR_CODE)));
        frame.addView(preview, -1, -1);
        frame.addView(new ScanGuide(ctx), -1, -1);
        var controls = new LinearLayout(ctx);
        controls.setGravity(android.view.Gravity.CENTER);
        var back = new Button(ctx);
        back.setText(android.R.string.cancel);
        back.setOnClickListener(v -> window.dismiss());
        controls.addView(back);
        if (ctx.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_FLASH)) {
            var light = new ToggleButton(ctx);
            light.setTextOn(ctx.getString(R.string.flash_on));
            light.setTextOff(ctx.getString(R.string.flash_off));
            light.setChecked(false);
            light.setOnCheckedChangeListener((b,on) -> preview.setTorch(on));
            controls.addView(light);
        }
        var hint = new TextView(ctx);
        hint.setText(R.string.quick_aim);
        hint.setBackgroundColor(0x99000000);
        hint.setTextColor(0xffffffff);
        hint.setGravity(android.view.Gravity.CENTER);
        hint.setPadding(16,24,16,24);
        frame.addView(hint,new FrameLayout.LayoutParams(-1,-2,android.view.Gravity.TOP));
        frame.addView(controls,new FrameLayout.LayoutParams(-1,-2,android.view.Gravity.BOTTOM));
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(frame,(view,insets) -> {
            var safe = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()
                    | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            controls.setPadding(safe.left,0,safe.right,safe.bottom + 16);
            hint.setPadding(16 + safe.left,24 + safe.top,16 + safe.right,24);
            return insets;
        });
        window.setContentView(frame);
        scanner = window;
        window.setOnDismissListener(d -> {
            preview.stopDecoding();
            preview.pause();
            if (scanner == window) scanner = null;
        });
        window.show();
        preview.decodeSingle(result -> {
            if (scanner != window || owner != ticket || !window.isShowing()) return;
            window.dismiss();
            receive(result.getText(), owner);
        });
        preview.addStateListener(new com.journeyapps.barcodescanner.CameraPreview.StateListener() {
            public void previewSized() {}
            public void previewStarted() {}
            public void previewStopped() {}
            public void cameraClosed() {}
            public void cameraError(Exception error) {
                if (scanner == window && active()) {
                    window.dismiss();
                    Toast.makeText(ctx, R.string.quick_unavailable, Toast.LENGTH_SHORT).show();
                }
            }
        });
        preview.resume();
    }

    private static final class ScanGuide extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(1);
        ScanGuide(android.content.Context ctx) { super(ctx); }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            float dp = getResources().getDisplayMetrics().density;
            float side = Math.min(getWidth()*.74f,getHeight()*.56f);
            float x = (getWidth()-side)/2f, y = (getHeight()-side)/2f;
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(3*dp);
            paint.setColor(0xffafa6ff);
            canvas.drawRoundRect(x,y,x+side,y+side,20*dp,20*dp,paint);
            float line = y + side*(.5f+.42f*(float)Math.sin(android.os.SystemClock.uptimeMillis()/440.0));
            paint.setColor(0xff8272ff);
            canvas.drawLine(x+16*dp,line,x+side-16*dp,line,paint);
            if (isShown()) postInvalidateDelayed(33);
        }
    }

    void clear() {
        clearGroup();
        discardIdentity();
        stopCamera();
        ticket++;
        waiting = false;
        if (popup != null) popup.dismiss();
        popup = null;
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    void release() {
        clear();
        for (View button : new View[]{plusButton, scanButton}) {
            if (button != null && button.getParent() instanceof LinearLayout) {
                button.setOnClickListener(null);
                ((LinearLayout) button.getParent()).removeView(button);
            }
        }
        scanButton = plusButton = null;
    }

    void position(View root) {
        if (popup != null) popup.dismiss();
        if (plusButton == null) {
            plusButton = root.findViewById(R.id.quick_plus);
            scanButton = root.findViewById(R.id.quick_scan);
        }
        LinearLayout brand = home.requireActivity().findViewById(R.id.quick_brand);
        if (brand == null || brand.getVisibility() == View.GONE) return;
        for (View button : new View[]{scanButton, plusButton}) {
            if (button.getParent() == brand) continue;
            ((LinearLayout) button.getParent()).removeView(button);
            brand.addView(button);
        }
    }

    void render(View root, boolean inbox, boolean contacts, Runnable create) {
        clear();
        View plus = plusButton;
        View scan = scanButton;
        plus.setVisibility(inbox && contacts && active() ? View.VISIBLE : View.GONE);
        scan.setVisibility(plus.getVisibility());
        plus.setOnClickListener(v -> {
            if (!active() || !v.isShown() || !v.hasWindowFocus()
                    || (dialog != null && dialog.isShowing())) return;
            var ctx = v.getContext();
            int owner = ticket;
            float density = ctx.getResources().getDisplayMetrics().density;
            int pad = Math.round(16 * density);
            var items = new LinearLayout(ctx);
            items.setOrientation(LinearLayout.VERTICAL);
            var scroll = new ScrollView(ctx);
            scroll.addView(items);
            int width = Math.min(Math.round(256 * density), root.getWidth() - 2 * pad);
            if (width <= 0) return;
            var window = new PopupWindow(scroll, width, -2, true);
            var surface = new android.graphics.drawable.GradientDrawable();
            surface.setColor(ctx.getColor(R.color.home_surface));
            surface.setCornerRadius(18 * density);
            window.setBackgroundDrawable(surface);
            window.setElevation(8 * density);
            window.setOutsideTouchable(true);
            window.setOnDismissListener(() -> { if (popup == window) popup = null; });
            items.setPadding(0, pad / 2, 0, pad / 2);
            int[][] actions = {{R.string.quick_add, R.drawable.ic_home_contacts},
                    {R.string.quick_group, R.drawable.ic_home_groups},
                    {R.string.quick_my, R.drawable.nx_quick_scan},
                    {R.string.quick_new, R.drawable.ic_home_messages}};
            for (int[] item : actions) {
                int id = item[0];
                if (id == R.string.quick_group && create == null) continue;
                var row = new TextView(ctx);
                row.setText(id);
                row.setTextColor(ctx.getColor(R.color.home_text));
                row.setTextSize(16);
                row.setMinHeight(3 * pad);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setPadding(pad, pad / 2, pad, pad / 2);
                row.setCompoundDrawablePadding(pad);
                var icon = ctx.getDrawable(item[1]).mutate();
                icon.setTint(ctx.getColor(R.color.home_accent));
                icon.setBounds(0,0,Math.round(22*density),Math.round(22*density));
                row.setCompoundDrawablesRelative(icon,null,null,null);
                if (id == R.string.quick_my && !mayIssue()) {
                    row.setEnabled(false);
                    row.setAlpha(.55f);
                    row.setText(R.string.quick_my_unavailable);
                } else {
                    row.setBackground(new android.graphics.drawable.RippleDrawable(
                            android.content.res.ColorStateList.valueOf(0x27635bff), null,
                            new android.graphics.drawable.ColorDrawable(0xffffffff)));
                    row.setOnClickListener(clicked -> {
                        if (popup != window) return;
                        window.dismiss();
                        if (owner != ticket || !active() || !v.isShown()) return;
                        if (id == R.string.quick_my) issueIdentity();
                        else if (id == R.string.quick_group && create != null) create.run();
                        else contacts(null, id == R.string.quick_new);
                    });
                }
                items.addView(row);
            }
            popup = window;
            scroll.setAlpha(.5f);
            window.showAsDropDown(v, 0, 0, android.view.Gravity.END);
            scroll.animate().alpha(1f).setDuration(140).start();
        });
        scan.setOnClickListener(v -> {
            if (!active() || !v.isShown() || !v.hasWindowFocus()) return;
            scanMenu(v);
        });
    }

    void invitationMenu(Runnable groups) {
        if (!active() || !home.isResumed()) return;
        clear();
        int owner = ticket;
        var ctx = home.requireContext();
        var labels = new java.util.ArrayList<String>();
        var actions = new java.util.ArrayList<Runnable>();
        labels.add(ctx.getString(R.string.quick_scan));
        actions.add(() -> scanMenu(home.requireView()));
        if (mayIssue()) {
            labels.add(ctx.getString(R.string.quick_my));
            actions.add(this::issueIdentity);
        }
        if (groups != null && groupScan != null && com.nexa.chat.BuildConfig.STAGE_GROUP_QR) {
            labels.add(ctx.getString(R.string.qr_group_manage));
            actions.add(groups);
        }
        dialog = new AlertDialog.Builder(ctx).setTitle(R.string.v4_qr)
                .setItems(labels.toArray(new String[0]), (d,index) -> {
                    if (ticket == owner && active() && home.isResumed()) actions.get(index).run();
                }).show();
    }

    private void scanMenu(View v) {
        if (!active() || !home.isResumed() || !v.isShown()) return;
        int owner = ticket;
        var ctx = v.getContext();
        dialog = new AlertDialog.Builder(ctx).setTitle(R.string.quick_scan)
                .setItems(new String[]{ctx.getString(R.string.quick_camera),
                        ctx.getString(R.string.quick_photo)}, (d, index) -> {
                    if (ticket != owner || !active() || !v.isShown()) return;
                    ticket++;
                    waiting = true;
                    try {
                        if (index == 0) camera.launch(android.Manifest.permission.CAMERA);
                        else gallery.launch("image/*");
                    } catch (android.content.ActivityNotFoundException | SecurityException ex) {
                        waiting = false;
                        Toast.makeText(ctx, R.string.quick_unavailable, Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    com.nexa.chat.feature.messaging.v4.ProjectionHost groupScan;
    Runnable refreshGroups;
    private com.nexa.chat.feature.messaging.v4.PrivateProjection scan;
    private AlertDialog groupPreview;

    void clearGroup() {
        if (scan != null) scan.close();
        scan = null;
        if (groupPreview != null) groupPreview.dismiss();
        groupPreview = null;
    }

    private void inspectGroup(String raw, int expected) {
        clearGroup();
        var source = groupScan;
        BooleanSupplier live = () -> expected == ticket && source == groupScan && active() && home.isResumed();
        scan = source.attach(live, () -> {
            if (groupPreview != null) groupPreview.dismiss();
            groupPreview=null;
        }, status -> {
            clearGroup();
            if (live.getAsBoolean()) {
                if (status == 409) refreshGroups.run();
                Toast.makeText(home.requireContext(), R.string.quick_unavailable,Toast.LENGTH_LONG).show();
            }
        });
        var flow=scan;
        flow.preview(raw, preview -> {
            if (flow != scan || !live.getAsBoolean() || !preview.expiresAt.isAfter(java.time.Instant.now())) return;
            String expiry = android.text.format.DateFormat.getTimeFormat(home.requireContext())
                    .format(java.util.Date.from(preview.expiresAt));
            groupPreview = new AlertDialog.Builder(home.requireContext())
                    .setTitle(R.string.v4_qr).setMessage(preview.title + "\n" + expiry)
                    .setNegativeButton(android.R.string.cancel,(d,w) -> clearGroup())
                    .setOnCancelListener(d -> clearGroup())
                    .setPositiveButton(R.string.v4_join,(d,w) -> {
                        if (flow != scan || !live.getAsBoolean()) return;
                        try {
                            flow.confirm(preview,(group,invite) -> {
                                clearGroup();
                                refreshGroups.run();
                            });
                        } catch (IllegalStateException expired) { clearGroup(); }
                    }).create();
            groupPreview.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            groupPreview.show();
            groupPreview.getWindow().getDecorView().postDelayed(() -> {
                if (scan == flow && groupPreview != null) clearGroup();
            }, Math.max(0,preview.expiresAt.toEpochMilli()-System.currentTimeMillis()));
        });
    }

    private void receive(String raw, int expected) {
        if (expected != ticket || !active()) return;
        if (com.nexa.chat.BuildConfig.STAGE_GROUP_QR && groupScan != null && raw != null && raw.matches(
                "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
            inspectGroup(raw,expected);
            return;
        }
        String number = QuickData.phone(raw);
        if (number != null) {
            dialog = new AlertDialog.Builder(home.requireContext()).setTitle(R.string.quick_preview)
                    .setMessage(number)
                    .setPositiveButton(android.R.string.ok, (d, which) -> {
                        if (ticket == expected && active()) contacts(number, false);
                    }).setNegativeButton(android.R.string.cancel, null).show();
        }
        else if (raw != null &&
                raw.matches("nexa[.]identity[.]v1[.][A-Za-z0-9_-]{43}")) {
            inspectPersonal(raw,expected);
        } else Toast.makeText(home.requireContext(), R.string.quick_invalid, Toast.LENGTH_LONG).show();
    }

    private void inspectPersonal(String raw, int expected) {
        discardIdentity();
        int request = identityRequest;
        var main = new android.os.Handler(android.os.Looper.getMainLooper());
        // A gallery result can arrive before onResume has refreshed discovery.
        Runnable scan = new Runnable() {
            int remaining = 40;
            public void run() {
                var source = invitations;
                if (request != identityRequest || ticket != expected || !active()) return;
                if (!home.isResumed() || source == null || !source.available()) {
                    if (--remaining > 0) main.postDelayed(this,100);
                    else if (home.isResumed()) Toast.makeText(home.requireContext(),R.string.quick_unavailable,Toast.LENGTH_LONG).show();
                    return;
                }
                issuing = true;
                showIdentityProgress();
                HomeFragment.identityTasks().execute(() -> {
                    if (request != identityRequest) return;
                    com.nexa.chat.feature.messaging.v4.QrInvitationAdapter.Identity result;
                    try { result = source.inspect(raw); }
                    catch (RuntimeException unavailable) { result = null; }
                    var identity = result;
                    main.post(() -> {
                        if (request != identityRequest || source != invitations || ticket != expected || !active()
                                || !home.isResumed()) { source.discard(identity); return; }
                        discardIdentity();
                        if (identity == null || identity.displayName == null || identity.displayName.trim().isEmpty() || !source.canInvite(identity)) {
                            source.discard(identity);
                            Toast.makeText(home.requireContext(),R.string.quick_invalid,Toast.LENGTH_LONG).show();
                            return;
                        }
                        int previewRequest = identityRequest;
                        boolean[] confirmed = {false};
                        var preview = new AlertDialog.Builder(home.requireContext()).setTitle(R.string.v4_qr)
                                .setMessage(identity.displayName)
                                .setOnDismissListener(d -> { if (!confirmed[0]) source.discard(identity); })
                                .setPositiveButton(R.string.contacts_invite,(d,i) -> {
                                    if (previewRequest != identityRequest || !mayIssue() || source != invitations) return;
                                    if (!source.canInvite(identity)) {
                                        Toast.makeText(home.requireContext(),R.string.quick_invalid,Toast.LENGTH_LONG).show();
                                        return;
                                    }
                                    confirmed[0] = true;
                                    sendInvitation(source,identity);
                                }).setNegativeButton(android.R.string.cancel,null).create();
                        identityWindow = preview;
                        preview.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                        preview.show();
                        main.postDelayed(() -> {
                            if (identityWindow == preview) discardIdentity();
                        }, Math.max(0,identity.expiresAt-System.currentTimeMillis()));
                    });
                });
            }
        };
        main.post(scan);
    }

    private void sendInvitation(com.nexa.chat.feature.messaging.v4.QrInvitationAdapter source,
            com.nexa.chat.feature.messaging.v4.QrInvitationAdapter.Identity invitation) {
        discardIdentity();
        int request = identityRequest;
        issuing = true;
        showIdentityProgress();
        var main = new android.os.Handler(android.os.Looper.getMainLooper());
        HomeFragment.identityTasks().execute(() -> {
            if (request != identityRequest) return;
            boolean result;
            try { result = source.confirm(invitation); } catch (RuntimeException denied) { result = false; }
            boolean sent = result;
            main.post(() -> {
                if (request != identityRequest || source != invitations) return;
                discardIdentity();
                if (active() && home.isResumed())
                    Toast.makeText(home.requireContext(),sent ? R.string.contacts_invite_sent : R.string.quick_unavailable,
                            Toast.LENGTH_LONG).show();
            });
        });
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
