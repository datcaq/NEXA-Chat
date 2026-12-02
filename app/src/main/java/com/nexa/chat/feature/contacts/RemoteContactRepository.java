package com.nexa.chat.feature.contacts;

import com.google.gson.JsonParseException;
import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import retrofit2.Call;
import retrofit2.Response;

/** Uses an injected authenticated Retrofit API. No routes or wire formats are configured here. */
public final class RemoteContactRepository<S, I> implements ContactRepository {
    private final Wire<S, I> wire;
    private final BooleanSupplier currentScope;

    public RemoteContactRepository(Wire<S, I> wire, BooleanSupplier currentScope) {
        this.wire = Objects.requireNonNull(wire);
        this.currentScope = Objects.requireNonNull(currentScope);
    }

    @Override public Optional<PublicContact> search(String canonicalPhone) throws IOException {
        requireScope();
        var result = wire.readSearch(execute(wire.search(canonicalPhone)));
        if (result == null) throw new IOException("Missing Contacts result");
        requireScope();
        return result;
    }

    @Override public void sendFriendRequest(UUID recipient, UUID operationId) throws IOException {
        requireScope();
        wire.requireConfirmedInvite(execute(wire.send(recipient, operationId)));
        requireScope();
    }

    private <T> Response<T> execute(Call<T> call) throws IOException {
        requireScope();
        Response<T> response;
        try {
            response = call.execute();
        } catch (JsonParseException | IllegalStateException invalidResponse) {
            throw new IOException("Invalid Contacts response");
        }
        try (var error = response.errorBody()) {
            requireScope();
            if (response.code() == 401) throw new Failure(Failure.Kind.SESSION_EXPIRED);
            if (response.code() == 429) throw new Failure(Failure.Kind.RATE_LIMITED);
            if (!response.isSuccessful()) throw new IOException("Contacts request failed");
            return response;
        }
    }

    private void requireScope() throws Failure {
        if (!currentScope.getAsBoolean()) throw new Failure(Failure.Kind.SESSION_EXPIRED);
    }

    /** Supplied only after exact wire approval. Calls use one authorized origin and no replay. */
    public interface Wire<S, I> {
        Call<S> search(String canonicalPhone);
        Call<I> send(UUID recipient, UUID operationId);

        /** Decode an approved positive or empty response. Malformed success throws IOException. */
        Optional<PublicContact> readSearch(Response<S> response) throws IOException;

        /** Validate the approved confirmation; generic HTTP success alone does not confirm a send. */
        void requireConfirmedInvite(Response<I> response) throws IOException;
    }
}
