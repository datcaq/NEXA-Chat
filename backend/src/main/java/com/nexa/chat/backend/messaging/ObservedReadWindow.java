package com.nexa.chat.backend.messaging;

import java.util.List;
import java.util.UUID;

/**
 * C1 internal calculation only. The caller must supply the complete ordered persisted
 * visible prefix above the committed cursor in this fenced lineage, never a client page.
 * Android can attest observation but the server cannot prove rendering.
 */
final class ObservedReadWindow {
  record Scope(UUID actor, UUID conversation, UUID lineage, long visibilityRevision) {
    Scope {
      if (actor == null || conversation == null || lineage == null || visibilityRevision < 0)
        throw new IllegalArgumentException();
    }
  }
  record Persisted(UUID id, long sequence) {}
  record Progress(Scope scope, long through) {}

  static long resolve(Progress current, Scope active, List<Persisted> visible,
                      List<UUID> observed, UUID through) {
    if (!active.equals(current.scope()) || current.through() < 0 || through == null)
      throw DirectRestErrors.MEMBERSHIP_CHANGED.failure();
    if (visible.stream().noneMatch(row -> through.equals(row.id())))
      throw DirectRestErrors.NOT_FOUND.failure();
    long last = 0;
    int index = 0;
    for (Persisted item : visible) {
      if (item.sequence() <= last || item.id() == null) throw new IllegalStateException();
      last = item.sequence();
      if (last <= current.through()) {
        if (through.equals(item.id())) return current.through();
        continue;
      }
      if (index >= observed.size() || !item.id().equals(observed.get(index++)))
        throw DirectRestErrors.INVALID_REQUEST.failure();
      if (through.equals(item.id())) {
        if (index != observed.size()) throw DirectRestErrors.INVALID_REQUEST.failure();
        return last;
      }
    }
    throw DirectRestErrors.NOT_FOUND.failure();
  }

  private ObservedReadWindow() {}
}
