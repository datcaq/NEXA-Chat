package com.nexa.chat.ui;

import android.Manifest;
import android.content.pm.PackageManager;
import android.view.*;
import android.widget.*;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.*;
import com.nexa.chat.R;
import com.nexa.chat.BuildConfig;

/** Presentation seam only. Port is bound to ONE verified account, epoch, conversation
 * and authority lineage. The media owner supplies frames and actual state on main. */
public final class CallPanel implements DefaultLifecycleObserver, AutoCloseable {
    public enum State {
        INCOMING(R.string.v4_incoming), OUTGOING(R.string.v4_outgoing),
        CONNECTING(R.string.v4_connecting), CONNECTED(R.string.v4_connected),
        RECONNECTING(R.string.v4_reconnecting), ENDED(R.string.v4_ended), FAILED(R.string.v4_failed);
        final int label;
        State(int label) { this.label = label; }
    }
    public enum Action { VOICE, VIDEO, ACCEPT, DECLINE, CANCEL, END, MUTE, SPEAKER, CAMERA, FLIP, JOIN, LEAVE }
    public interface Port {
        boolean current();
        default Object admission() { return this; }
        default boolean busy() { return false; }
        default int statusLabel() { return 0; }
        default void releaseTiles() {}
        default boolean available(Action action) { return true; }
        boolean allowed(Action action);
        boolean video();
        boolean muted();
        boolean cameraOn();
        boolean speaker();
        State state();
        String identity();
        long connectedElapsedRealtime();
        // Newly bound local/remote surfaces or participant tiles, detached on clear.
        java.util.List<View> tiles();
        void dispatch(Action action);
        void observe(Runnable refresh);
        void detach();
    }

    private final AppCompatActivity host;
    private final Port port;
    private final LinearLayout slot;
    private androidx.activity.result.ActivityResultLauncher<String[]> consent;
    private android.app.Dialog dialog;
    private LinearLayout content;
    private Action pending;
    private State requestedFrom;
    private Object pendingAdmission;
    private String[] requested;
    private boolean resultReady, granted, closed;
    private Chronometer timer;
    private ImageView portraitImage;
    private android.graphics.Bitmap bitmap;
    void peerImage(android.graphics.Bitmap next) {
        bitmap=next;
        if(portraitImage==null)return;
        portraitImage.setImageDrawable(null);
        if(next!=null) {
            var photo=androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(host.getResources(),next);
            photo.setCircular(true);
            portraitImage.setImageDrawable(photo);
        }
    }
    private long renderId;

    private final boolean group;

    public CallPanel(AppCompatActivity activity, LinearLayout header, Port scoped) {
        this(activity, header, scoped, false);
    }

    CallPanel(AppCompatActivity activity, LinearLayout header, Port scoped, boolean group) {
        this.group = group;
        host = activity;
        port = scoped;
        slot = new LinearLayout(host);
        header.addView(slot);
        port.observe(this::render);
        host.getLifecycle().addObserver(this);
    }

    private void ask(String[] names) {
        // Each request gets one registration so results from a superseded prompt cannot
        // authorize an identical action on another call.
        consent = host.getActivityResultRegistry().register("call-"+java.util.UUID.randomUUID(),
                new ActivityResultContracts.RequestMultiplePermissions(), grants -> {
                    if (pending == null || closed || requested != names) return;
                    granted = true;
                    for (String permission : names)
                        granted &= Boolean.TRUE.equals(grants.get(permission));
                    resultReady = true;
                    completePermission();
                });
        consent.launch(names);
    }

    private void forgetPermission() {
        if (consent != null) consent.unregister();
        consent = null;
        pending = null;
        requestedFrom = null;
        pendingAdmission = null;
        requested = null;
        granted = resultReady = false;
    }

    // Android can return a permission result before the activity has resumed.
    // Check both the original admission and the exact requested transition again.
    private void completePermission() {
        if (!resultReady || !host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) return;
        Action action = pending;
        boolean relevant = action != null && permitted(action) && port.admission() == pendingAdmission
                && port.state() == requestedFrom && port.available(action)
                && java.util.Arrays.equals(requested, permissions(action));
        boolean accepted = granted && relevant && ready(action);
        forgetPermission();
        if (accepted) port.dispatch(action);
        else if (relevant) Toast.makeText(host, R.string.call_permission, Toast.LENGTH_SHORT).show();
    }

    private boolean permitted(Action a) {
        return !closed && port.current() && port.allowed(a)
                && host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED);
    }

    private String[] permissions(Action a) {
        String[] media = mediaPermissions(a);
        // The isolated TV3 relay and SFU use private addresses on API 37.
        // Use the same grant and lifecycle checks as microphone/camera consent.
        if (BuildConfig.DEBUG && BuildConfig.STAGE_CALLING && android.os.Build.VERSION.SDK_INT >= 37
                && (a == Action.VOICE || a == Action.VIDEO || a == Action.ACCEPT || a == Action.JOIN)
                && ("https://127.0.0.1:36444".equals(BuildConfig.AUTH_BASE_URL)
                    || "https://127.0.0.1:36445".equals(BuildConfig.AUTH_BASE_URL)
                    || "https://10.0.2.2:36444".equals(BuildConfig.AUTH_BASE_URL)
                    || "https://10.0.2.2:36445".equals(BuildConfig.AUTH_BASE_URL))) {
            String[] required = java.util.Arrays.copyOf(media, media.length + 1);
            required[media.length] = Manifest.permission.ACCESS_LOCAL_NETWORK;
            return required;
        }
        return media;
    }

    private String[] mediaPermissions(Action a) {
        if (a == Action.CAMERA && !port.cameraOn()) return new String[]{Manifest.permission.CAMERA};
        if (a == Action.VIDEO || ((a == Action.ACCEPT || a == Action.JOIN) && port.video()))
            return new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA};
        if (a == Action.VOICE || a == Action.ACCEPT || a == Action.JOIN || (a == Action.MUTE && port.muted()))
            return new String[]{Manifest.permission.RECORD_AUDIO};
        return new String[0];
    }

    private boolean ready(Action a) {
        for (String p : permissions(a)) if (host.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    private void act(Action a) {
        if (!permitted(a)) return;
        if (pending != null) {
            if (a != Action.END && a != Action.DECLINE && a != Action.CANCEL && a != Action.LEAVE) return;
            forgetPermission();
        }
        if (!port.available(a)) {
            Toast.makeText(host, a == Action.VIDEO ? R.string.v4_video_off : R.string.v4_voice_off,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (ready(a)) port.dispatch(a);
        else {
            pending = a;
            requestedFrom = port.state();
            pendingAdmission = port.admission();
            requested = permissions(a);
            try { ask(requested); }
            catch (IllegalStateException | SecurityException unavailable) {
                forgetPermission();
                Toast.makeText(host, R.string.call_permission, Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void icon(Action action, int drawable, int label) {
        if (!port.allowed(action)) return;
        var button = ConversationScreen.icon(host,drawable,label);
        long ticket = renderId;
        button.setOnClickListener(v -> { if (ticket == renderId && v.isEnabled()) act(action); });
        if (!port.available(action)) {
            button.setEnabled(false);
            button.setAlpha(0.48f);
            int hint = port.busy() ? R.string.call_busy :
                    action == Action.VIDEO ? R.string.v4_video_off : R.string.v4_voice_off;
            button.setContentDescription(host.getText(hint));
            button.setTooltipText(host.getText(hint));
        }
        slot.addView(button);
    }

    private int dp(int value) {
        return Math.round(value * host.getResources().getDisplayMetrics().density);
    }

    private android.graphics.drawable.GradientDrawable disk(int color) {
        var shape = new android.graphics.drawable.GradientDrawable();
        shape.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        shape.setColor(color);
        return shape;
    }

    private void button(LinearLayout line, Action a, int label) {
        if (!port.allowed(a)) return;
        long ticket = renderId;
        if (line == slot) {
            Button join = new Button(host);
            join.setText(label);
            join.setEnabled(port.available(a));
            join.setOnClickListener(v -> { if (ticket == renderId) act(a); });
            line.addView(join);
            return;
        }
        boolean end = a == Action.END || a == Action.LEAVE || a == Action.CANCEL || a == Action.DECLINE;
        boolean accept = a == Action.ACCEPT || a == Action.JOIN || label == android.R.string.ok;
        boolean on = a == Action.MUTE && port.muted() || a == Action.CAMERA && !port.cameraOn()
                || a == Action.SPEAKER && port.speaker();
        int icon = R.drawable.nx_call_voice;
        if (label == android.R.string.ok) icon = R.drawable.call_tick;
        else if (end) icon = R.drawable.call_hangup;
        else if (a == Action.MUTE) icon = R.drawable.nx_mic;
        else if (a == Action.CAMERA) icon = R.drawable.nx_call_video;
        else if (a == Action.FLIP) icon = R.drawable.call_rotate;
        else if (a == Action.SPEAKER) icon = R.drawable.call_loud;
        var cell = new LinearLayout(host);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setContentDescription(host.getString(label));
        cell.setEnabled(port.available(a));
        cell.setAlpha(cell.isEnabled() ? 1f : .55f);
        cell.setOnClickListener(v -> { if (ticket == renderId && v.isEnabled()) act(a); });
        var image = new ImageView(host);
        image.setImageResource(icon);
        image.setColorFilter(on ? 0xff123568 : 0xffffffff);
        image.setPadding(dp(14),dp(14),dp(14),dp(14));
        image.setBackground(disk(accept ? 0xff09875c : end ? 0xffe84651 : on ? 0xffffffff : 0x72001847));
        cell.addView(image,dp(54),dp(54));
        TextView caption = new TextView(host);
        caption.setText(label);
        caption.setTextSize(12);
        caption.setGravity(Gravity.CENTER);
        caption.setTextColor(0xffffffff);
        caption.setPadding(dp(2),dp(5),dp(2),0);
        caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        cell.addView(caption);
        cell.setForeground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x44ffffff),null,null));
        line.addView(cell,new LinearLayout.LayoutParams(dp(56),-2,1f));
    }

    private void clear() {
        renderId++;
        portraitImage=null;
        slot.removeAllViews();
        if (timer != null) timer.stop();
        timer = null;
        if (content != null) {
            for (int i=0; i<content.getChildCount(); i++)
                if (content.getChildAt(i) instanceof GridLayout) ((GridLayout)content.getChildAt(i)).removeAllViews();
            content.removeAllViews();
        }
        port.releaseTiles();
        if (dialog != null) dialog.dismiss();
        dialog = null;
        content = null;
    }

    private void render() {
        if (closed) return;
        if (!port.current() || host.isFinishing() || host.isDestroyed()) { close(); return; }
        clear();
        if (!host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)) return;
        State state = port.state();
        if (state == null) {
            if (port.allowed(Action.JOIN)) { button(slot,Action.JOIN,R.string.v4_join); return; }
            icon(Action.VOICE,R.drawable.nx_call_voice,R.string.v4_voice);
            icon(Action.VIDEO,R.drawable.nx_call_video,R.string.v4_video);
            return;
        }
        dialog = new android.app.Dialog(host, R.style.Theme_NEXAChat);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        var window = dialog.getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false);
        content = new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                port.video() ? new int[]{0xff172e4b,0xff081222} : new int[]{0xff096df3,0xff124ed5}));
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
            var safe = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()
                    | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        TextView heading = new TextView(host);
        heading.setTextAppearance(R.style.NexaSection);
        heading.setGravity(Gravity.CENTER);
        heading.setTextColor(0xffffffff);
        heading.setTextSize(21);
        heading.setPadding(dp(12),dp(10),dp(12),dp(4));
        int label = port.statusLabel();
        heading.setMaxLines(3);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        String title = port.identity();
        if (title == null || title.trim().isEmpty())
            title = host.getString(group ? R.string.projection_group : R.string.projection_user);
        heading.setText(title+"\n"+host.getString(port.video() ? R.string.v4_video : R.string.v4_voice)
                +" · "+host.getString(label == 0 ? state.label : label));
        boolean portrait = host.getResources().getConfiguration().orientation
                != android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        boolean portraitCard = !group && (state != State.CONNECTED || !port.video());
        if (portraitCard && portrait) {
            content.addView(new Space(host),new LinearLayout.LayoutParams(-1,0,1f));
            TextView initials = new TextView(host);
            String name = title.trim();
            int last = name.lastIndexOf(' ') + 1;
            String letters = name.substring(0,name.offsetByCodePoints(0,1));
            if (last > 0) letters += name.substring(last,name.offsetByCodePoints(last,1));
            initials.setText(letters.toUpperCase(java.util.Locale.getDefault()));
            initials.setTextColor(0xff174994);
            initials.setTextSize(36);
            initials.setGravity(Gravity.CENTER);
            initials.setBackground(disk(0xffdceaff));
            initials.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            var portraitBox=new FrameLayout(host);
            portraitBox.addView(initials,-1,-1);
            portraitImage=new ImageView(host);
            portraitBox.addView(portraitImage,-1,-1);
            peerImage(bitmap);
            content.addView(portraitBox,dp(116),dp(116));
        }
        content.addView(heading);
        if (state == State.CONNECTED && port.connectedElapsedRealtime() > 0) {
            timer = new Chronometer(host);
            timer.setBase(port.connectedElapsedRealtime());
            timer.setTextColor(0xff8effd2);
            timer.setTextSize(17);
            timer.start();
            content.addView(timer);
        }
        var grid = new GridLayout(host);
        var tiles = state == State.CONNECTED && (group || port.video()) && resumed()
                ? port.tiles() : java.util.Collections.<View>emptyList();
        int columns = group && !port.video() ? 1 : tiles.size() > 1 ? 2 : 1;
        float density = host.getResources().getDisplayMetrics().density;
        FrameLayout stage = new FrameLayout(host);
        if (!group && port.video()) {
            for (View tile : tiles) {
                boolean self = host.getString(R.string.call_local_video).contentEquals(
                        String.valueOf(tile.getContentDescription()));
                if (self && tile instanceof SurfaceView) ((SurfaceView)tile).setZOrderMediaOverlay(true);
                var box = new FrameLayout.LayoutParams(self ? dp(portrait ? 96 : 68) : -1,
                        self ? dp(portrait ? 132 : 88) : -1,Gravity.TOP | Gravity.END);
                if (self) box.setMargins(dp(8),dp(8),dp(12),dp(8));
                stage.addView(tile,box);
            }
        }
        grid.setColumnCount(columns);
        for (int i=0;group && i<tiles.size();i++) {
            var params = new GridLayout.LayoutParams(GridLayout.spec(i/columns,1f),GridLayout.spec(i%columns,1f));
            params.width = params.height = 0;
            if (group) {
                int gap = Math.round(4 * density);
                params.setMargins(gap, gap, gap, gap);
                params.height = Math.round((port.video() ? 192 : 84) * density);
            }
            params.setGravity(Gravity.FILL);
            grid.addView(tiles.get(i),params);
        }
        if (group) {
            var roster = new ScrollView(host);
            roster.setFillViewport(port.video());
            roster.addView(grid, new ScrollView.LayoutParams(-1,-2));
            content.addView(roster,new LinearLayout.LayoutParams(-1,0,1));
        } else content.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        var scroll = new HorizontalScrollView(host);
        var line = new LinearLayout(host);
        scroll.setFillViewport(true);
        scroll.setHorizontalScrollBarEnabled(false);
        line.setGravity(Gravity.CENTER_HORIZONTAL);
        line.setPadding(dp(4),dp(8),dp(4),dp(16));
        scroll.addView(line);
        button(line,Action.DECLINE,R.string.v4_decline);
        button(line,Action.ACCEPT,R.string.v4_accept);
        button(line,Action.JOIN,R.string.v4_join);
        button(line,Action.CANCEL,R.string.v4_cancel);
        boolean terminal = state == State.ENDED || state == State.FAILED;
        if (!port.video()) button(line,Action.SPEAKER,port.speaker()?R.string.v4_ear:R.string.v4_speaker);
        button(line,Action.CAMERA,port.cameraOn()?R.string.v4_disable:R.string.v4_enable);
        if (port.video()) button(line,Action.MUTE,port.muted()?R.string.v4_unmute:R.string.v4_mute);
        button(line,Action.END,terminal ? android.R.string.ok : R.string.v4_end);
        button(line,Action.LEAVE,R.string.v4_leave);
        if (!port.video()) button(line,Action.MUTE,port.muted()?R.string.v4_unmute:R.string.v4_mute);
        boolean overlay = !group && port.video() && state==State.CONNECTED;
        if (overlay && port.allowed(Action.SPEAKER)) {
            var extra=new LinearLayout(host);
            extra.setGravity(Gravity.CENTER);
            extra.setOrientation(LinearLayout.VERTICAL);
            var dots=new TextView(host);
            dots.setGravity(Gravity.CENTER);
            dots.setText("•••");
            dots.setTextSize(19);
            dots.setTextColor(0xffffffff);
            dots.setBackground(disk(0x99081427));
            extra.addView(dots,dp(54),dp(54));
            var more=new TextView(host);
            more.setText(R.string.nexa_call_more);
            more.setTextSize(12);
            more.setTextColor(0xffffffff);
            more.setPadding(0,dp(5),0,0);
            extra.addView(more);
            long version=renderId;
            extra.setOnClickListener(v -> {
                if(version!=renderId || !permitted(Action.SPEAKER))return;
                var menu=new PopupMenu(host,v);
                menu.getMenu().add(port.speaker()?R.string.v4_ear:R.string.v4_speaker);
                menu.setOnMenuItemClickListener(item -> {
                    if(version==renderId) act(Action.SPEAKER);
                    return true;
                });
                menu.show();
            });
            line.addView(extra,new LinearLayout.LayoutParams(dp(56),-2,1f));
        } else if (!overlay && port.video()) {
            button(line,Action.SPEAKER,port.speaker()?R.string.v4_ear:R.string.v4_speaker);
        }
        if(!overlay) button(line,Action.FLIP,R.string.v4_flip);
        content.addView(scroll);
        if (overlay) {
            content.removeView(stage);
            content.removeView(scroll);
            var backdrop=content.getBackground();
            content.setBackground(null);
            var full=new FrameLayout(host);
            full.setBackground(backdrop);
            full.addView(stage,-1,-1);
            var top=new FrameLayout(host);
            top.setBackground(new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xd0001026,0x00001026}));
            top.addView(content,-1,-2);
            heading.setPadding(dp(56),dp(8),dp(56),dp(2));
            heading.setMaxLines(2);
            if(port.allowed(Action.FLIP)) {
                var flip=new ImageButton(host);
                flip.setBackground(disk(0x88001026));
                flip.setImageResource(R.drawable.call_rotate);
                flip.setContentDescription(host.getString(R.string.v4_flip));
                long version=renderId;
                flip.setOnClickListener(v->{if(version==renderId) act(Action.FLIP);});
                var lp=new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.TOP|Gravity.END);
                lp.setMargins(0,dp(6),dp(10),0);
                top.addView(flip,lp);
            }
            full.addView(top,new FrameLayout.LayoutParams(-1,-2,Gravity.TOP));
            scroll.setBackground(new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                    new int[]{0xeb001026,0x00001026}));
            full.addView(scroll,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(content,null);
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(full,(v,insets)->{
                var safe=insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()
                        | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
                v.setPadding(safe.left,safe.top,safe.right,safe.bottom);
                return insets;
            });
            top.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
                for(int i=0;i<stage.getChildCount();i++){
                    var tile=stage.getChildAt(i);
                    if(tile.getLayoutParams().width>0)tile.setTranslationY(b-t);
                }
            });
            dialog.setContentView(full);
        } else dialog.setContentView(content);
        dialog.setCancelable(terminal);
        long ticket = renderId;
        if (terminal) dialog.setOnCancelListener(d -> {
            if (ticket == renderId && permitted(Action.END) && port.state() == state) port.dispatch(Action.END);
        });
        dialog.show();
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private boolean resumed() {
        return host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED);
    }

    public void onStart(LifecycleOwner owner) { if (!resumed()) render(); }
    public void onResume(LifecycleOwner owner) { render(); completePermission(); }
    public void onPause(LifecycleOwner owner) { port.releaseTiles(); }
    public void onStop(LifecycleOwner owner) { forgetPermission(); clear(); }
    public void onDestroy(LifecycleOwner owner) { close(); }
    public void close() {
        if (closed) return;
        closed = true;
        forgetPermission();
        clear();
        host.getLifecycle().removeObserver(this);
        if (slot.getParent() instanceof ViewGroup) ((ViewGroup)slot.getParent()).removeView(slot);
        port.detach();
    }
}
