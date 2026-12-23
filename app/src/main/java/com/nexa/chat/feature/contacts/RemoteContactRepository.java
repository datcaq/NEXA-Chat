package com.nexa.chat.feature.contacts;

import com.google.gson.JsonParseException;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.auth.session.SessionSnapshot;
import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import okhttp3.OkHttpClient;
import retrofit2.Call;
import retrofit2.Response;
import retrofit2.Retrofit;

/** Uses an injected authenticated Retrofit API. No routes or wire formats are configured here. */
public class RemoteContactRepository<S, I> implements ContactRepository {
    private final Wire<S, I> wire;
    private final BooleanSupplier currentScope;

    public RemoteContactRepository(Wire<S, I> wire, BooleanSupplier currentScope) {
        this.wire = Objects.requireNonNull(wire);
        this.currentScope = Objects.requireNonNull(currentScope);
    }

    /** Compose only when the owner-approved wire is supplied. No provider enables this yet. */
    public static <S, I> RemoteContactRepository<S, I> bind(
            Retrofit template, ForegroundAuthSession auth, SessionSnapshot scope,
            Function<Retrofit, Wire<S, I>> wireFactory) {
        var retrofit = scopedRetrofit(template, auth, scope);
        return new RemoteContactRepository<>(wireFactory.apply(retrofit),
                () -> auth.isCurrentScope(scope.getCurrentUserId(), scope.getSessionEpoch()));
    }

    static Retrofit scopedRetrofit(Retrofit template, ForegroundAuthSession auth, SessionSnapshot scope) {
        UUID user = scope.getCurrentUserId();
        UUID epoch = scope.getSessionEpoch();
        if (user == null || !auth.isCurrentScope(user, epoch)) {
            throw new IllegalArgumentException("Contacts requires a current authenticated scope");
        }
        if (!(template.callFactory() instanceof OkHttpClient)) {
            throw new IllegalArgumentException("Contacts requires an OkHttp template");
        }
        var client = auth.scopedHttpClient((OkHttpClient) template.callFactory(), user, epoch);
        return template.newBuilder().client(client).build();
    }

    @Override public Optional<PublicContact> search(String canonicalPhone) throws IOException {
        requireScope();
        var result = wire.readSearch(execute(wire.search(canonicalPhone), wire.concealedSearchNotFound()));
        if (result == null) throw new IOException("Missing Contacts result");
        requireScope();
        return result;
    }

    @Override public void sendFriendRequest(UUID recipient, UUID operationId) throws IOException {
        requireScope();
        wire.requireConfirmedInvite(execute(wire.send(recipient, operationId)));
        requireScope();
    }

    final <T> Response<T> execute(Call<T> call) throws IOException {
        return execute(call, false);
    }

    private <T> Response<T> execute(Call<T> call, boolean concealedSearchNotFound) throws IOException {
        requireScope();
        Response<T> response;
        try {
            response = call.execute();
        } catch (ForegroundAuthSession.ScopeExpired expired) {
            throw new Failure(Failure.Kind.SESSION_EXPIRED);
        } catch (JsonParseException | IllegalStateException invalidResponse) {
            throw new IOException("Invalid Contacts response");
        }
        try (var error = response.errorBody()) {
            requireScope();
            if (response.code() == 401) throw new Failure(Failure.Kind.SESSION_EXPIRED);
            if (response.code() == 429) throw new Failure(Failure.Kind.RATE_LIMITED);
            if (!response.isSuccessful() && !(concealedSearchNotFound && response.code() == 404)) throw new IOException("Contacts request failed");
            return response;
        }
    }

    final void requireScope() throws Failure {
        if (!currentScope.getAsBoolean()) throw new Failure(Failure.Kind.SESSION_EXPIRED);
    }

    /** Supplied only after exact wire approval. Calls use one authorized origin and no replay. */
    public interface Wire<S, I> {
        Call<S> search(String canonicalPhone);
        default boolean concealedSearchNotFound() { return false; }
        Call<I> send(UUID recipient, UUID operationId);

        /** Decode an approved positive or empty response. Malformed success throws IOException. */
        Optional<PublicContact> readSearch(Response<S> response) throws IOException;

        /** Validate the approved confirmation; generic HTTP success alone does not confirm a send. */
        void requireConfirmedInvite(Response<I> response) throws IOException;
    }
}
