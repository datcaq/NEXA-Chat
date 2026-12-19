package com.nexa.chat.feature.groups.repository;

import com.nexa.chat.feature.groups.model.GroupModels.*;
import java.util.List;
import java.util.UUID;

public interface GroupRepository extends AutoCloseable {
  /** Idempotent; cancel owned requests. Already admitted callbacks still require an epoch guard. */
  @Override
  void close();

  interface Result<T> {
    void success(T value);

    void failure(String code);
  }

  void groups(int page, Result<Page<Summary>> callback);

  void create(String key, Create request, Result<Created> callback);

  void details(String group, Result<Summary> callback);

  void members(String group, int page, Result<Page<Member>> callback);

  void outgoing(String group, int page, Result<Page<Invitation>> callback);

  void invitations(int page, Result<Page<Invitation>> callback);

  void respond(String invitation, boolean accept, Result<Invitation> callback);

  // Lifecycle is available only on explicitly admitted serving candidates.
  default UUID lifecycleSession() { return null; }
  default void refreshInbox() {}
  default void authority(String group, Result<Authority> callback) { callback.failure("UNAVAILABLE"); }
  default void period(String group, String target, Result<Period> callback) { callback.failure("UNAVAILABLE"); }
  default void invite(String group, Invite request, Result<List<Invitation>> callback) { callback.failure("UNAVAILABLE"); }
  default void leave(String group, UUID period, Result<Void> callback) { callback.failure("UNAVAILABLE"); }
  default void remove(String group, UUID user, UUID period, Result<Void> callback) { callback.failure("UNAVAILABLE"); }
  default void transfer(String group, UUID operation, Transfer request, Result<Void> callback) {
    callback.failure("UNAVAILABLE");
  }
}
