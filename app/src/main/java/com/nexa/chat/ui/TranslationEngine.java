package com.nexa.chat.ui;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.translate.*;
import java.util.function.Consumer;

/** Invoked on the conversation worker, never from a UI callback. */
interface TranslationEngine {
    String translate(String body, String target, boolean wifi, Consumer<String> status) throws Exception;
    java.util.Set<String> installed() throws Exception;
    void delete(String code) throws Exception;

    static boolean eligible(String raw) {
        if (raw == null || raw.length() > 4000 || raw.trim().isEmpty()) return false;
        String text = raw.trim();
        return text.codePoints().anyMatch(Character::isLetter)
                && !text.matches("(?is).*(://|www[.]|@|geo:|tel:|mailto:|[a-z0-9-]+[.][a-z]{2,}\\b).*")
                && !text.matches("(?i)[a-f0-9-]{20,}|[a-z0-9]+[_:/-][a-z0-9_:/-]+|[A-Za-z0-9_-]{22,}")
                && !text.matches("[+0-9., -]+[NSEWnsew]?[ ,]+[+0-9., -]+[NSEWnsew]?");
    }
}

final class DeviceEngine implements TranslationEngine {
    @Override public String translate(String body, String tag, boolean wifi, Consumer<String> status) throws Exception {
        String target = TranslateLanguage.fromLanguageTag(tag);
        if (target == null) throw new IllegalArgumentException();
        String source;
        try (var identification = LanguageIdentification.getClient()) {
            source = TranslateLanguage.fromLanguageTag(Tasks.await(identification.identifyLanguage(body)));
        }
        if (source == null || target == null || source.equals(target)) throw new IllegalArgumentException();
        if (Thread.interrupted()) throw new InterruptedException();
        var options = new TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build();
        try (var translator = Translation.getClient(options)) {
            var conditions = new DownloadConditions.Builder();
            if (wifi) conditions.requireWifi();
            var download = translator.downloadModelIfNeeded(conditions.build());
            if (!download.isComplete()) status.accept(source);
            Tasks.await(download, 90, java.util.concurrent.TimeUnit.SECONDS);
            if (Thread.interrupted()) throw new InterruptedException();
            status.accept(source);
            return Tasks.await(translator.translate(body), 30, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    @Override public java.util.Set<String> installed() throws Exception {
        var found = new java.util.TreeSet<String>();
        for (var model : Tasks.await(RemoteModelManager.getInstance()
                .getDownloadedModels(TranslateRemoteModel.class))) found.add(model.getLanguage());
        return found;
    }

    @Override public void delete(String code) throws Exception {
        Tasks.await(RemoteModelManager.getInstance().deleteDownloadedModel(
                new TranslateRemoteModel.Builder(code).build()));
    }
}
