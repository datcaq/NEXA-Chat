package com.nexa.chat.lab;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.media.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.nexa.chat.lab.LabTransport.require;

/** One user-initiated capture or playback. Close on cancel or lifecycle stop. */
public final class LabAudio implements AutoCloseable {
    private final LabTyped typed;
    private final AtomicBoolean used = new AtomicBoolean();
    private volatile boolean cancelled;

    public LabAudio(LabTyped typed) { this.typed = typed; }

    public static boolean requestMicrophone(Activity activity, int requestCode) {
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            return true;
        activity.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, requestCode);
        return false;
    }

    private void check() throws IOException {
        typed.lab.check();
        if (cancelled || Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
    }

    /** Worker thread. Release the button to finish. Cancel discards the recording. */
    public byte[] record(android.content.Context activity, AtomicBoolean pressed) throws IOException {
        check();
        require(used.compareAndSet(false, true) && activity.checkSelfPermission(
                Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED);
        int mono = AudioFormat.CHANNEL_IN_MONO, pcm = AudioFormat.ENCODING_PCM_16BIT;
        int min = AudioRecord.getMinBufferSize(16000, mono, pcm);
        require(min > 0);
        AudioRecord recorder = new AudioRecord(MediaRecorder.AudioSource.MIC, 16000, mono, pcm,
                Math.max(4096, min));
        byte[] data = new byte[60 * 32000];
        int size = 0;
        try {
            check();
            recorder.startRecording();
            while (pressed.get() && size < data.length) {
                check();
                int n = recorder.read(data, size, Math.min(640, data.length - size));
                if (n <= 0) throw new IOException("Capture unavailable");
                size += n;
            }
            check();
            if (size == 0) throw new IOException("Empty capture");
            return LabTyped.wav(Arrays.copyOf(data, size));
        } finally {
            recorder.release();
            Arrays.fill(data, (byte) 0);
        }
    }

    public void play(UUID message) throws IOException {
        check();
        require(used.compareAndSet(false, true));
        playBytes(typed.playback(message));
    }

    void preview(byte[] wav) throws IOException {
        check();
        require(used.compareAndSet(false, true));
        LabTyped.validate(wav);
        playBytes(wav.clone());
    }

    private void playBytes(byte[] audio) throws IOException {
        AudioTrack track = new AudioTrack.Builder().setAudioFormat(new AudioFormat.Builder()
                .setSampleRate(16000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STREAM).build();
        try {
            check();
            track.play();
            for (int offset = 44; offset < audio.length;) {
                check();
                int n = track.write(audio, offset, Math.min(640, audio.length - offset));
                if (n <= 0) throw new IOException("Playback unavailable");
                offset += n;
            }
            track.stop();
        } finally {
            track.release();
            Arrays.fill(audio, (byte) 0);
        }
    }

    @Override public void close() { cancelled = true; }
}
