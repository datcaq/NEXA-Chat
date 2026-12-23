package com.nexa.chat.feature.translation;

import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.translate.*;
import java.util.*;
import java.util.function.*;
import com.nexa.chat.feature.translation.TranslationSession.Direction;

/** Debug only. The explicit menu action requests model assets over Wi-Fi, never cloud translation. */
public final class OnDeviceTranslation implements TranslationSession.Engine {
    private final Map<Direction,Translator> clients = new EnumMap<>(Direction.class);
    private boolean closed;

    @Override public void translate(Direction direction, Supplier<String> source, Consumer<String> complete) {
        if (closed) return;
        Translator client = clients.computeIfAbsent(direction, key -> {
            boolean english = key == Direction.EN_TO_VI;
            return Translation.getClient(new TranslatorOptions.Builder()
                    .setSourceLanguage(english ? TranslateLanguage.ENGLISH : TranslateLanguage.VIETNAMESE)
                    .setTargetLanguage(english ? TranslateLanguage.VIETNAMESE : TranslateLanguage.ENGLISH)
                    .build());
        });
        client.downloadModelIfNeeded(new DownloadConditions.Builder().requireWifi().build())
                .addOnCompleteListener(model -> {
                    if (closed) return;
                    if (!model.isSuccessful()) { complete.accept(null); return; }
                    String body = source.get();
                    if (closed || body == null) return;
                    try {
                        client.translate(body).addOnCompleteListener(task -> {
                            if (!closed) complete.accept(task.isSuccessful() ? task.getResult() : null);
                        });
                    } catch (RuntimeException unavailable) { complete.accept(null); }
                });
    }

    @Override public void close() {
        closed = true;
        for (Translator client : clients.values()) client.close();
        clients.clear();
    }
}
