package com.nexa.chat.feature.messaging.realtime;

import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.text.format.DateUtils;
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
    private SeekBar seek;
    private TextView elapsed, total;
    private ScopedMediaData source;
    private boolean closed, ready, playing, dragging;
    private int width, height, duration;
    private final Runnable tick = this::refresh;

    ScopedVideo(AppCompatActivity host, ConversationScreen screen, BooleanSupplier current) {
        this.host = host;
        this.screen = screen;
        this.current = current;
    }

    void open(ConversationImages.Entry file) {
        if (closed || !current.getAsBoolean() || !"video/mp4".equals(file.mimeType)) return;
        var root = screen.destination(R.string.v4_play, false);
        var frame = new FrameLayout(host);
        frame.setBackgroundColor(android.graphics.Color.BLACK);
        root.addView(frame, new LinearLayout.LayoutParams(-1,0,1));
        surface = new SurfaceView(host);
        surface.setSecure(true);
        frame.addView(surface, new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        frame.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> fit());
        surface.getHolder().addCallback(this);
        var timeline = new LinearLayout(host);
        timeline.setGravity(Gravity.CENTER_VERTICAL);
        int inset = Math.round(16 * host.getResources().getDisplayMetrics().density);
        timeline.setPaddingRelative(inset, 0, inset, 0);
        elapsed = new TextView(host);
        elapsed.setTextColor(host.getColor(R.color.home_text));
        elapsed.setText(DateUtils.formatElapsedTime(0));
        total = new TextView(host);
        total.setTextColor(host.getColor(R.color.home_text));
        seek = new SeekBar(host);
        seek.setContentDescription(host.getString(R.string.media_seek));
        seek.setEnabled(false);
        seek.setSaveEnabled(false);
        seek.setMinimumHeight(3 * inset);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
            public void onProgressChanged(SeekBar bar, int value, boolean user) {
                if (!user || closed) return;
                elapsed.setText(DateUtils.formatElapsedTime(value / 1000L));
                if (!dragging) seekTo(value); // Keyboard and accessibility actions.
            }
            public void onStopTrackingTouch(SeekBar bar) {
                if (!dragging) return;
                dragging = false;
                seekTo(bar.getProgress());
            }
        });
        timeline.addView(elapsed);
        timeline.addView(seek, new LinearLayout.LayoutParams(0, -2, 1));
        timeline.addView(total);
        root.addView(timeline);
        control = new Button(host);
        control.setText(R.string.v4_loading);
        control.setEnabled(false);
        root.addView(control);
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) {}
            public void onViewDetachedFromWindow(View v) { close(); }
        });
        host.getLifecycle().addObserver(this);
        try { file.fetch.accept(data -> host.runOnUiThread(() -> prepare(data))); }
        catch (RuntimeException failure) { fail(); }
    }

    private void fit() {
        if (closed || width <= 0 || height <= 0) return;
        View parent = (View) surface.getParent();
        float scale = Math.min(parent.getWidth()/(float)width,parent.getHeight()/(float)height);
        if (scale <= 0) return;
        var lp = surface.getLayoutParams();
        int w = Math.round(width * scale), h = Math.round(height * scale);
        if (lp.width == w && lp.height == h) return;
        lp.width = w;
        lp.height = h;
        surface.setLayoutParams(lp);
    }

    private boolean active(MediaPlayer instance) {
        if (closed || instance != player) return false;
        if (!current.getAsBoolean()) { close(); return false; }
        return true;
    }

    private boolean interactive() {
        return ready && active(player) && surface.isShown() && surface.getHolder().getSurface().isValid()
                && host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED);
    }

    private void prepare(byte[] data) {
        if (closed || player != null || !current.getAsBoolean()) {
            ScopedMediaData.erase(data);
            if (!closed && player == null) close();
            return;
        }
        var media = ScopedMediaData.take("video/mp4", data);
        if (media == null) { fail(); return; }
        source = media;
        try {
            player = new MediaPlayer();
            player.setDataSource(new MediaDataSource() {
                public long getSize() { return media.size(); }
                public int readAt(long offset, byte[] dest, int start, int count) {
                    return media.read(offset, dest, start, count);
                }
                public void close() { media.close(); }
            });
            if (surface.getHolder().getSurface().isValid()) player.setDisplay(surface.getHolder());
            player.setOnErrorListener((p, w, e) -> { if (active(p)) fail(); return true; });
            player.setOnPreparedListener(p -> {
                if (!active(p)) return;
                width = p.getVideoWidth();
                height = p.getVideoHeight();
                fit();
                duration = Math.max(0, p.getDuration());
                seek.setMax(duration);
                seek.setEnabled(duration > 0);
                if (duration > 0) total.setText(DateUtils.formatElapsedTime(duration / 1000L));
                ready = true;
                control.setEnabled(true);
                control.setText(R.string.v4_play);
            });
            player.setOnCompletionListener(p -> {
                if (!active(p)) return;
                playing = false;
                control.removeCallbacks(tick);
                if (!dragging) position(duration);
                control.setText(R.string.v4_play);
            });
            player.setOnSeekCompleteListener(p -> {
                if (active(p) && ready && !dragging) position(p.getCurrentPosition());
            });
            control.setOnClickListener(v -> {
                if (!interactive()) return;
                if (playing) { pause(); return; }
                try {
                    player.start();
                    playing = true;
                    control.setText(R.string.v4_pause);
                    refresh();
                } catch (IllegalStateException error) { fail(); }
            });
            player.prepareAsync();
        } catch (RuntimeException error) { fail(); }
    }

    private void position(int millis) {
        int value = Math.max(0, Math.min(millis, duration));
        seek.setProgress(value);
        elapsed.setText(DateUtils.formatElapsedTime(value / 1000L));
    }

    private void seekTo(int millis) {
        if (!interactive() || duration <= 0) return;
        try { player.seekTo((long) millis, MediaPlayer.SEEK_CLOSEST); }
        catch (IllegalStateException failure) { fail(); }
    }

    private void refresh() {
        control.removeCallbacks(tick);
        if (!playing) return;
        if (!interactive()) { pause(); return; }
        try {
            if (!dragging) position(player.getCurrentPosition());
            control.postDelayed(tick, 400);
        } catch (IllegalStateException failure) { fail(); }
    }

    private void pause() {
        dragging = false;
        control.removeCallbacks(tick);
        if (closed || !ready) return;
        try {
            if (playing) player.pause();
            playing = false;
            position(player.getCurrentPosition());
            control.setText(R.string.v4_play);
        } catch (IllegalStateException failure) { fail(); }
    }

    private void fail() {
        if (closed) return;
        control.setText(R.string.v4_error);
        close();
    }

    private void close() {
        if (closed) return;
        closed = true;
        ready = playing = dragging = false;
        control.removeCallbacks(tick);
        control.setEnabled(false);
        seek.setEnabled(false);
        surface.getHolder().removeCallback(this);
        host.getLifecycle().removeObserver(this);
        try {
            if (player != null) player.release();
        } finally {
            player = null;
            if (source != null) source.close();
            source = null;
        }
    }
    public void onPause(LifecycleOwner owner) { pause(); }
    public void onDestroy(LifecycleOwner owner) { close(); }
    public void surfaceCreated(SurfaceHolder holder) {
        if (player != null && active(player)) player.setDisplay(holder);
    }
    public void surfaceDestroyed(SurfaceHolder holder) {
        pause();
        if (player != null) player.setDisplay(null);
    }
    public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) { fit(); }
}
