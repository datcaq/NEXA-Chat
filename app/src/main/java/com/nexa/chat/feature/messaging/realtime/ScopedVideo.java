package com.nexa.chat.feature.messaging.realtime;

import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.*;
import com.nexa.chat.R;
import com.nexa.chat.ui.ConversationScreen;
import java.util.function.BooleanSupplier;

/** Playback only from the existing verified download. No URL, shared file or saved bytes. */
final class ScopedVideo implements DefaultLifecycleObserver, SurfaceHolder.Callback {
    private final AppCompatActivity host;
    private final ConversationScreen screen;
    private final BooleanSupplier current;
    private MediaPlayer player;
    private SurfaceView surface;
    private Button control;
    private boolean closed, ready;
    private int width, height;

    ScopedVideo(AppCompatActivity host, ConversationScreen screen, BooleanSupplier current) {
        this.host = host;
        this.screen = screen;
        this.current = current;
    }

    void open(ConversationImages.Entry file) {
        var root = screen.destination(R.string.v4_play, false);
        var frame = new FrameLayout(host);
        frame.setBackgroundColor(android.graphics.Color.BLACK);
        root.addView(frame, new LinearLayout.LayoutParams(-1,0,1));
        surface = new SurfaceView(host);
        frame.addView(surface, new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        frame.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> fit());
        surface.getHolder().addCallback(this);
        control = new Button(host);
        control.setText(R.string.v4_loading);
        control.setEnabled(false);
        root.addView(control);
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) {}
            public void onViewDetachedFromWindow(View v) { close(); }
        });
        host.getLifecycle().addObserver(this);
        file.fetch.accept(data -> host.runOnUiThread(() -> prepare(data)));
    }

    private void fit() {
        if (closed || width <= 0 || height <= 0) return;
        View parent = (View) surface.getParent();
        float scale = Math.min(parent.getWidth()/(float)width,parent.getHeight()/(float)height);
        if (scale <= 0) return;
        var lp = surface.getLayoutParams();
        lp.width = Math.round(width*scale);
        lp.height = Math.round(height*scale);
        surface.setLayoutParams(lp);
    }

    private void prepare(byte[] data) {
        if (closed || !current.getAsBoolean()) return;
        if (data == null || data.length == 0 || data.length > 32*1024*1024) { fail(); return; }
        player = new MediaPlayer();
        try {
            player.setDataSource(new MediaDataSource() {
                public long getSize() { return data.length; }
                public int readAt(long offset, byte[] dest, int start, int count) {
                    if (offset < 0 || offset >= data.length) return -1;
                    int n = Math.min(count, data.length-(int)offset);
                    System.arraycopy(data,(int)offset,dest,start,n);
                    return n;
                }
                public void close() { java.util.Arrays.fill(data,(byte)0); }
            });
            player.setDisplay(surface.getHolder());
            player.setOnErrorListener((p,w,e) -> { fail(); return true; });
            player.setOnPreparedListener(p -> {
                if (closed || !current.getAsBoolean()) { close(); return; }
                width = p.getVideoWidth();
                height = p.getVideoHeight();
                fit();
                ready = true;
                control.setEnabled(true);
                control.setText(R.string.v4_play);
            });
            player.setOnCompletionListener(p -> control.setText(R.string.v4_play));
            control.setOnClickListener(v -> {
                if (!current.getAsBoolean()) { close(); return; }
                if (!ready || !surface.isShown() || !host.getLifecycle().getCurrentState()
                        .isAtLeast(Lifecycle.State.RESUMED)) return;
                if (player.isPlaying()) pause();
                else { player.start(); control.setText(R.string.v4_pause); }
            });
            player.prepareAsync();
        } catch (RuntimeException error) { fail(); }
    }

    private void pause() {
        if (ready && player.isPlaying()) player.pause();
        if (ready) control.setText(R.string.v4_play);
    }
    private void fail() { control.setText(R.string.v4_error); close(); }
    private void close() {
        if (closed) return;
        closed = true;
        ready = false;
        control.setEnabled(false);
        surface.getHolder().removeCallback(this);
        host.getLifecycle().removeObserver(this);
        if (player != null) player.release();
        player = null;
    }
    public void onPause(LifecycleOwner owner) { pause(); }
    public void onDestroy(LifecycleOwner owner) { close(); }
    public void surfaceCreated(SurfaceHolder holder) { if (player != null) player.setDisplay(holder); }
    public void surfaceDestroyed(SurfaceHolder holder) {
        pause();
        if (player != null) player.setDisplay(null);
    }
    public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) { fit(); }
}
