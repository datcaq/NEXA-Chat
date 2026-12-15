package com.nexa.chat.feature.privacy;

import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.*;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import okhttp3.*;

/** One verified Home store. No Activity, credentials or saved state. */
public final class PrivacyModel extends ViewModel {
    public enum State { LOADING, SAVING, READY, CONFIRMED, REVIEW, ERROR, HIDDEN, RETIRED }

    public final class Setting {
        public final UUID peer;
        public final String label;
        private final MutableLiveData<State> events = new MutableLiveData<>();
        private PrivacyHttp confirmed;
        // Navigation only. Never use this hint as permission or current block state.
        private boolean keepBlockShortcut;
        private Boolean intent;
        private Call pending;

        private Setting(UUID peer, String label) {
            this.peer = peer;
            this.label = label;
        }

        public LiveData<State> events() { return events; }
        public Boolean value() { return confirmed == null ? null : confirmed.value; }
        public Boolean intent() { return intent; }
        public boolean busy() { return pending != null; }

        public void reload() {
            if (!busy() && active()) run(null);
        }

        public void change(boolean desired) {
            if (!active() || busy() || confirmed == null || confirmed.value == desired) return;
            intent = desired;
            run(desired);
        }

        private void run(Boolean desired) {
            long version = confirmed == null ? -1 : confirmed.version;
            pending = client.newCall(PrivacyHttp.request(origin, user, peer, desired, version));
            pending.enqueue(new Callback() {
                @Override public void onFailure(Call call, IOException error) {
                    deliver(call, 0, null);
                }

                @Override public void onResponse(Call call, Response response) {
                    try (response) {
                        if (peer != null && desired != null && response.code() == 204) {
                            deliver(call, 204, new PrivacyHttp(desired, -1));
                        } else if ((peer == null || desired == null) && response.code() == 200
                                && response.body() != null && !response.body().source().request(16385)) {
                            var result = PrivacyHttp.parse(response.body().string(), peer == null);
                            if (desired != null && (result.value != desired || result.version != version + 1))
                                throw new IOException();
                            deliver(call, 200, result);
                        } else deliver(call, response.isSuccessful() ? 0 : response.code(), null);
                    } catch (IOException | RuntimeException invalid) {
                        deliver(call, 0, null);
                    }
                }

                private void deliver(Call call, int code, PrivacyHttp result) {
                    main.execute(() -> {
                        if (pending != call || !active()) return;
                        pending = null;
                        PrivacyHttp previous = confirmed;
                        confirmed = result;
                        if (result == null) {
                            // No automatic replay, including on ambiguous PUT/PATCH.
                            if (desired != null && (code == 0 || code >= 500 || code == 409)) reload();
                            else events.setValue(code == 404 ? State.HIDDEN : State.ERROR);
                            return;
                        }
                        boolean recoveredUnblock = keepBlockShortcut && !result.value;
                        keepBlockShortcut = peer != null && result.value;
                        boolean attempted = intent != null;
                        if (Boolean.valueOf(result.value).equals(intent)) intent = null;
                        events.setValue(intent != null ? State.REVIEW
                                : attempted ? State.CONFIRMED : State.READY);
                        if (attempted || recoveredUnblock || previous != null && previous.value != result.value)
                            changes.setValue(++revision);
                    });
                }
            });
            events.setValue(desired == null ? State.LOADING : State.SAVING);
        }

        private void retire() {
            if (pending != null) pending.cancel();
            pending = null;
            keepBlockShortcut = false;
            confirmed = null;
            intent = null;
            events.setValue(State.RETIRED);
        }
    }

    private final UUID user;
    private final BooleanSupplier current;
    private final OkHttpClient client;
    private final HttpUrl origin;
    private final Executor main;
    private boolean closed;
    private final Map<UUID, Setting> peers = new LinkedHashMap<>();
    private final MutableLiveData<Integer> changes = new MutableLiveData<>();
    private int revision;
    public final Setting discovery = new Setting(null, null);

    PrivacyModel(UUID user, BooleanSupplier current, OkHttpClient client, HttpUrl origin, Executor main) {
        this.user = user;
        this.current = current;
        this.client = client;
        this.origin = origin;
        this.main = main;
    }

    public static PrivacyModel bind(ViewModelStore store, ForegroundAuthSession auth,
                                    UUID user, UUID epoch, String origin) {
        HttpUrl url = HttpUrl.get(origin);
        if (!url.isHttps() || !auth.isCurrentScope(user, epoch)) return null;
        ViewModelStoreOwner owner = () -> store;
        return new ViewModelProvider(owner, new ViewModelProvider.Factory() {
            @Override public <T extends ViewModel> T create(Class<T> type) {
                return type.cast(new PrivacyModel(user, () -> auth.isCurrentScope(user, epoch),
                        auth.scopedHttpClient(new OkHttpClient(), user, epoch), url,
                        new Handler(Looper.getMainLooper())::post));
            }
        }).get(PrivacyModel.class);
    }

    public boolean active() { return !closed && current.getAsBoolean(); }
    public LiveData<Integer> changes() { return changes; }

    public Setting friend(UUID peer, String label) {
        if (!active() || peer == null || user.equals(peer)) return null;
        return peers.computeIfAbsent(peer, id -> new Setting(id, label));
    }

    public List<Setting> outgoing() {
        var entries = new ArrayList<Setting>();
        if (active()) for (Setting s : peers.values()) {
            if (s.keepBlockShortcut || s.intent != null) entries.add(s);
        }
        return entries;
    }

    @Override protected void onCleared() {
        closed = true;
        discovery.retire();
        for (Setting setting : peers.values()) setting.retire();
        peers.clear();
    }
}
