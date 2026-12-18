package com.nexa.chat.ui;

import android.Manifest;
import android.content.pm.PackageManager;
import android.view.*;
import android.widget.*;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.*;
import com.nexa.chat.R;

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
    private final androidx.activity.result.ActivityResultLauncher<String[]> consent;
    private android.app.Dialog dialog;
    private LinearLayout content;
    private Action pending;
    private State requestedFrom;
    private boolean closed;

    CallPanel(AppCompatActivity activity, LinearLayout header, Port scoped) {
        host = activity;
        port = scoped;
        slot = new LinearLayout(host);
        header.addView(slot);
        consent = host.getActivityResultRegistry().register("call-"+java.util.UUID.randomUUID(),
                new ActivityResultContracts.RequestMultiplePermissions(), grants -> {
                    Action action = pending;
                    pending = null;
                    if (action != null && !closed && port.current() && port.state() == requestedFrom
                            && permitted(action) && port.available(action) && ready(action)) port.dispatch(action);
                });
        host.getLifecycle().addObserver(this);
        port.observe(this::render);
        render();
    }

    private boolean permitted(Action a) {
        return !closed && port.current() && port.allowed(a)
                && host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED);
    }

    private String[] permissions(Action a) {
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
        if (!permitted(a) || pending != null) return;
        if (!port.available(a)) {
            Toast.makeText(host, a == Action.VIDEO ? R.string.v4_video_off : R.string.v4_voice_off,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (ready(a)) port.dispatch(a);
        else {
            pending = a;
            requestedFrom = port.state();
            consent.launch(permissions(a));
        }
    }

    private void icon(Action action, int drawable, int label) {
        if (!port.allowed(action)) return;
        var button = ConversationScreen.icon(host,drawable,label);
        button.setOnClickListener(v -> act(action));
        slot.addView(button);
    }

    private void button(LinearLayout line, Action a, int label) {
        if (!port.allowed(a)) return;
        Button b = new Button(host);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(v -> act(a));
        line.addView(b);
    }

    private void clear() {
        slot.removeAllViews();
        if (content != null) {
            for (int i=0; i<content.getChildCount(); i++)
                if (content.getChildAt(i) instanceof GridLayout) ((GridLayout)content.getChildAt(i)).removeAllViews();
            content.removeAllViews();
        }
        if (dialog != null) dialog.dismiss();
        dialog = null;
        content = null;
    }

    private void render() {
        if (closed) return;
        if (!port.current()) { close(); return; }
        clear();
        if (!host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)) return;
        State state = port.state();
        if (state == null) {
            icon(Action.VOICE,R.drawable.nx_call_voice,R.string.v4_voice);
            icon(Action.VIDEO,R.drawable.nx_call_video,R.string.v4_video);
            return;
        }
        dialog = new android.app.Dialog(host, R.style.Theme_NEXAChat);
        content = new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setBackgroundResource(R.color.home_background);
        TextView heading = new TextView(host);
        heading.setTextAppearance(R.style.NexaSection);
        heading.setGravity(Gravity.CENTER);
        heading.setCompoundDrawablesWithIntrinsicBounds(0,R.drawable.ic_home_profile,0,0);
        heading.setText(port.identity()+"\n"+host.getString(state.label));
        content.addView(heading);
        if (state == State.CONNECTED && port.connectedElapsedRealtime() > 0) {
            var timer = new Chronometer(host);
            timer.setBase(port.connectedElapsedRealtime());
            timer.start();
            content.addView(timer);
        }
        var grid = new GridLayout(host);
        var tiles = port.tiles();
        int columns = tiles.size() > 1 ? 2 : 1;
        grid.setColumnCount(columns);
        for (int i=0;i<tiles.size();i++) {
            var params = new GridLayout.LayoutParams(GridLayout.spec(i/columns,1f),GridLayout.spec(i%columns,1f));
            params.width = params.height = 0;
            params.setGravity(Gravity.FILL);
            grid.addView(tiles.get(i),params);
        }
        content.addView(grid,new LinearLayout.LayoutParams(-1,0,1));
        var scroll = new HorizontalScrollView(host);
        var line = new LinearLayout(host);
        scroll.addView(line);
        button(line,Action.ACCEPT,R.string.v4_accept);
        button(line,Action.DECLINE,R.string.v4_decline);
        button(line,Action.CANCEL,R.string.v4_cancel);
        button(line,Action.JOIN,R.string.v4_join);
        button(line,Action.END,R.string.v4_end);
        button(line,Action.LEAVE,R.string.v4_leave);
        button(line,Action.MUTE,port.muted()?R.string.v4_unmute:R.string.v4_mute);
        button(line,Action.SPEAKER,port.speaker()?R.string.v4_ear:R.string.v4_speaker);
        button(line,Action.CAMERA,port.cameraOn()?R.string.v4_disable:R.string.v4_enable);
        button(line,Action.FLIP,R.string.v4_flip);
        content.addView(scroll);
        dialog.setContentView(content);
        boolean terminal = state == State.ENDED || state == State.FAILED;
        dialog.setCancelable(terminal);
        if (terminal) dialog.setOnCancelListener(d -> {
            if (permitted(Action.END) && port.state() == state) port.dispatch(Action.END);
        });
        dialog.show();
    }

    public void onStart(LifecycleOwner owner) { render(); }
    public void onStop(LifecycleOwner owner) { pending = null; clear(); }
    public void onDestroy(LifecycleOwner owner) { close(); }
    public void close() {
        if (closed) return;
        closed = true;
        pending = null;
        clear();
        host.getLifecycle().removeObserver(this);
        consent.unregister();
        ((ViewGroup)slot.getParent()).removeView(slot);
        port.detach();
    }
}
