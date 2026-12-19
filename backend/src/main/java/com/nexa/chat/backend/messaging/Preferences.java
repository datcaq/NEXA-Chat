package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** Called under Inbox admission and the authenticated account lock. */
record Preferences(JdbcTemplate db, UUID actor, String kind) {
  record Key(UUID conversation, UUID authority) {}
  record Change(String kind, UUID conversation, UUID authority, boolean desired, long expected) {}
  record Entry(Change change, long result) {}

  long revision() {
    return db.queryForObject("select coalesce(max(revision),0) from v4_revision where actor=? and kind=?",
        Long.class, actor, kind);
  }

  Set<Key> selected() {
    return new HashSet<>(db.query("select conversation,authority from v4_preference where actor=? and kind=?",
        (r,i) -> new Key(r.getObject(1,UUID.class),r.getObject(2,UUID.class)),actor,kind));
  }

  long apply(UUID operation, Change change) {
    db.update("insert into v4_revision(actor,kind) values (?,?) on conflict do nothing",actor,kind);
    long current = db.queryForObject("select revision from v4_revision where actor=? and kind=? for update",
        Long.class,actor,kind);
    var prior = db.query("""
        select kind,conversation,authority,desired,expected,result from v4_operation
        where actor=? and operation=?
        """,(r,i) -> new Entry(new Change(r.getString(1),r.getObject(2,UUID.class),
            r.getObject(3,UUID.class),r.getBoolean(4),r.getLong(5)),r.getLong(6)),actor,operation);
    if (!prior.isEmpty()) {
      if (!prior.getFirst().change().equals(change)) throw IDEMPOTENCY_CONFLICT.failure();
      return prior.getFirst().result();
    }
    if (current != change.expected()) throw REVISION_CONFLICT.failure();
    int changed = db.update(change.desired()
        ? "insert into v4_preference values (?,?,?,?) on conflict do nothing"
        : "delete from v4_preference where actor=? and kind=? and conversation=? and authority=?",
        actor,kind,change.conversation(),change.authority());
    if (changed != 0) {
      if (current == Long.MAX_VALUE) throw REVISION_CONFLICT.failure();
      db.update("update v4_revision set revision=? where actor=? and kind=?",++current,actor,kind);
    }
    db.update("insert into v4_operation values (?,?,?,?,?,?,?,?)",actor,kind,operation,
        change.conversation(),change.authority(),change.desired(),change.expected(),current);
    return current;
  }
}
