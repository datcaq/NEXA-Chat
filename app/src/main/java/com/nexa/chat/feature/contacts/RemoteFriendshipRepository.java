package com.nexa.chat.feature.contacts;

import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.auth.session.SessionSnapshot;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import retrofit2.Call;
import retrofit2.Retrofit;

/** Friendship capability for an authenticated Contacts wire supplied by the host. */
public final class RemoteFriendshipRepository<S, I, Q, F, M>
        extends RemoteContactRepository<S, I> implements FriendshipRepository {
    private final FriendshipWire<S, I, Q, F, M> wire;
    private final UUID account;

    RemoteFriendshipRepository(FriendshipWire<S, I, Q, F, M> wire,
                               UUID account, BooleanSupplier currentScope) {
        super(wire, currentScope);
        this.wire = wire;
        this.account = Objects.requireNonNull(account);
    }

    /** The factory supplies approved routes and decoders. The repository defines neither. */
    public static <S, I, Q, F, M> FriendshipRepository bindFriendship(
            Retrofit template, ForegroundAuthSession auth, SessionSnapshot scope,
            Function<Retrofit, FriendshipWire<S, I, Q, F, M>> factory) {
        var retrofit = scopedRetrofit(template, auth, scope);
        UUID user = scope.getCurrentUserId();
        UUID epoch = scope.getSessionEpoch();
        return new RemoteFriendshipRepository<>(factory.apply(retrofit), user,
                () -> auth.isCurrentScope(user, epoch));
    }

    @Override public Snapshot loadFriendships() throws IOException {
        requireScope();
        var inbox = wire.readInbox(execute(wire.inbox()));
        requireScope();
        if (inbox == null || inbox.stream().anyMatch(
                row -> row == null || !account.equals(row.recipient) || account.equals(row.sender.id))) {
            throw new IOException("Invalid scoped inbox");
        }
        var friends = wire.readFriends(execute(wire.friends()));
        requireScope();
        if (friends == null || friends.stream().anyMatch(row -> row == null || account.equals(row.id))) {
            throw new IOException("Invalid scoped friends list");
        }
        return new Snapshot(inbox, friends);
    }

    @Override public void respond(UUID invitationId, FriendshipRepository.Response decision,
                                  UUID operationId) throws IOException {
        requireScope();
        wire.requireConfirmedResponse(execute(wire.respond(invitationId, decision, operationId)), invitationId, decision);
        requireScope();
    }

    public interface FriendshipWire<S, I, Q, F, M> extends Wire<S, I> {
        Call<Q> inbox();
        Call<F> friends();
        Call<M> respond(UUID invitationId, FriendshipRepository.Response decision, UUID operationId);
        List<Invitation> readInbox(retrofit2.Response<Q> response) throws IOException;
        List<Person> readFriends(retrofit2.Response<F> response) throws IOException;
        void requireConfirmedResponse(retrofit2.Response<M> response) throws IOException;
        default void requireConfirmedResponse(retrofit2.Response<M> response, UUID invitation,
                                              FriendshipRepository.Response decision) throws IOException {
            requireConfirmedResponse(response);
        }
    }
}
