package com.nexa.chat.feature.profile;

import android.os.Handler;
import android.os.Looper;
import com.google.gson.JsonObject;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession.SelfProfile;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import okhttp3.*;

final class ProfileHttp implements ProfileMutation {
    private final UUID user;
    private final BooleanSupplier live;
    private final OkHttpClient client;
    private final HttpUrl endpoint;
    private final Executor main;

    ProfileHttp(ForegroundAuthSession auth, UUID user, UUID epoch, String origin) {
        this(user, () -> auth.isCurrentScope(user, epoch),
                auth.scopedHttpClient(new OkHttpClient(), user, epoch),
                HttpUrl.get(origin), new Handler(Looper.getMainLooper())::post);
    }

    ProfileHttp(UUID user, BooleanSupplier live, OkHttpClient client, HttpUrl origin, Executor main) {
        this.user = user;
        this.live = live;
        this.client = client;
        this.endpoint = origin.resolve("/api/v1/users/me");
        this.main = main;
    }

    @Override public boolean current(UUID id) { return user.equals(id) && live.getAsBoolean(); }

    @Override public Runnable submit(JsonObject edit, Completion done) {
        var request = new Request.Builder().url(endpoint);
        if (edit != null) request.patch(RequestBody.create(edit.toString(), MediaType.get("application/json")));
        return dispatch(request.build(), edit != null, done);
    }

    // Deliberately not attached to the picker. Upload requires a separate user action.
    Runnable upload(SelfProfile base, AvatarUpload image, Completion done) {
        if (!current(base.id) || !endpoint.isHttps()) throw new IllegalStateException();
        Request request = new Request.Builder().url(endpoint.newBuilder().addPathSegment("avatar").build())
                .post(image.multipart(base.version)).build();
        return dispatch(request, true, (result, profile) -> {
            if (result == Result.OK && (profile.version != base.version + 1
                    || !"/api/v1/users/me/avatar".equals(profile.avatarUrl))) {
                done.finish(Result.UNAVAILABLE, null);
            } else {
                done.finish(result, profile);
            }
        });
    }

    private Runnable dispatch(Request request, boolean mutation, Completion done) {
        Call call = client.newCall(request);
        call.enqueue(new Callback() {
            private void deliver(Result result, SelfProfile profile) {
                main.execute(() -> {
                    if (!call.isCanceled() && current(user)) done.finish(result, profile);
                });
            }
            @Override public void onFailure(Call ignored, IOException failure) {
                deliver(Result.UNAVAILABLE, null);
            }
            @Override public void onResponse(Call ignored, Response response) {
                try (response) {
                    if (response.code() == 200 && response.body() != null) {
                        deliver(Result.OK, SelfProfile.parse(response.body().string(), user));
                    } else if (response.code() == 409 && mutation) {
                        deliver(Result.CONFLICT, null);
                    } else if (response.code() == 400) {
                        deliver(Result.INVALID, null);
                    } else deliver(Result.UNAVAILABLE, null);
                } catch (IOException | RuntimeException invalid) {
                    deliver(Result.UNAVAILABLE, null);
                }
            }
        });
        return call::cancel;
    }
}
