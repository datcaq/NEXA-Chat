package com.nexa.chat.feature.calling;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import androidx.annotation.RequiresApi;

/** Owns only a route explicitly chosen during this call. Never changes stream volume or global mute. */
final class RtcAudioRoute {
    private final Context context;
    private final AudioManager audio;
    private Runnable unwatch;
    private boolean legacyOwned, legacySpeaker;
    private int legacyMode;

    RtcAudioRoute(Context context) {
        this.context = context;
        audio = context.getSystemService(AudioManager.class);
    }

    boolean supported() {
        if (audio == null || context.checkSelfPermission(Manifest.permission.MODIFY_AUDIO_SETTINGS)
                != PackageManager.PERMISSION_GRANTED) return false;
        try {
            if (Build.VERSION.SDK_INT >= 31) return Modern.supported(audio);
            boolean earpiece = false, speaker = false;
            for (AudioDeviceInfo target : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                earpiece |= target.getType() == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE;
                speaker |= target.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
            }
            return earpiece && speaker;
        } catch (RuntimeException unavailable) { return false; }
    }

    @SuppressWarnings("deprecation")
    boolean isSpeaker() {
        if (!supported()) return false;
        try {
            return Build.VERSION.SDK_INT >= 31 ? Modern.isSpeaker(audio) : audio.isSpeakerphoneOn();
        } catch (RuntimeException unavailable) { return false; }
    }

    @SuppressWarnings("deprecation")
    boolean select(boolean speaker, Runnable changed) {
        if (!supported()) return false;
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                if (unwatch == null) unwatch = Modern.watch(audio, context, changed);
                if (!Modern.select(audio, speaker)) { release(); return false; }
                return true;
            }
            if (!legacyOwned) {
                legacyMode = audio.getMode();
                if (legacyMode != AudioManager.MODE_NORMAL && legacyMode != AudioManager.MODE_IN_COMMUNICATION)
                    return false;
                legacySpeaker = audio.isSpeakerphoneOn();
                legacyOwned = true;
                audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
            }
            audio.setSpeakerphoneOn(speaker);
            return audio.isSpeakerphoneOn() == speaker;
        } catch (RuntimeException unavailable) { release(); return false; }
    }

    @SuppressWarnings("deprecation")
    void release() {
        if (unwatch != null) {
            Runnable stop = unwatch;
            unwatch = null;
            try { stop.run(); } catch (RuntimeException ignored) { /* service unavailable */ }
        }
        if (legacyOwned) {
            legacyOwned = false;
            try {
                if (audio.getMode() == AudioManager.MODE_IN_COMMUNICATION) {
                    try { audio.setSpeakerphoneOn(legacySpeaker); }
                    finally { audio.setMode(legacyMode); }
                }
            } catch (RuntimeException ignored) { /* never retain a failed audio service */ }
        }
    }

    @RequiresApi(31)
    private static final class Modern {
        static boolean isSpeaker(AudioManager audio) {
            var device = audio.getCommunicationDevice();
            return device != null && device.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
        }
        static boolean supported(AudioManager audio) {
            int next = isSpeaker(audio) ? AudioDeviceInfo.TYPE_BUILTIN_EARPIECE : AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
            return find(audio, next) != null;
        }
        static AudioDeviceInfo find(AudioManager audio, int type) {
            for (var d : audio.getAvailableCommunicationDevices()) if (d.getType() == type) return d;
            return null;
        }
        static boolean select(AudioManager audio, boolean speaker) {
            var d = find(audio, speaker ? AudioDeviceInfo.TYPE_BUILTIN_SPEAKER : AudioDeviceInfo.TYPE_BUILTIN_EARPIECE);
            return d != null && audio.setCommunicationDevice(d);
        }
        static Runnable watch(AudioManager audio, Context context, Runnable changed) {
            AudioManager.OnCommunicationDeviceChangedListener listener = device -> changed.run();
            audio.addOnCommunicationDeviceChangedListener(context.getMainExecutor(), listener);
            return () -> {
                try { audio.removeOnCommunicationDeviceChangedListener(listener); }
                finally { audio.clearCommunicationDevice(); }
            };
        }
    }
}
