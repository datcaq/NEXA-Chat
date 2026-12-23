package com.nexa.chat.backend.auth;

import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.privacy.PostgresRelationshipWriter;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.transaction.support.TransactionTemplate;

/** Only run on the disposable database produced by prepare.py. */
public class InternalCheck {
  public static void main(String[] args) throws Exception {
    var ds = new DriverManagerDataSource("jdbc:postgresql://db:5432/nexa_day7_android_disposable",
        "nexa_staging",Files.readString(Path.of("/run/password")).strip());
    var db = new JdbcTemplate(ds);
    var manager = new DataSourceTransactionManager(ds);
    var store = new PostgresAuthStore(ds,manager,Clock.systemUTC());
    var rotation = new PasswordRotation(db,new TransactionTemplate(manager),store::lockCurrentSession);
    var actor = UUID.randomUUID();
    var session = UUID.randomUUID();
    var password = UUID.randomUUID().toString();
    var encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    db.update("insert into users(id) values (?)",actor);
    db.update("""
        insert into nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,enabled)
        values (?, ?, ?, true)
        """,actor,"+1202"+ThreadLocalRandom.current().nextInt(1000000,9999999),encoder.encode(password));
    db.update("""
        insert into nexa_auth_candidate.sessions(id,user_id,created_at,absolute_expires_at)
        values (?,?,now(),now()+interval '1 hour')
        """,session,actor);
    var gate = new CyclicBarrier(2);
    try (var workers = Executors.newFixedThreadPool(2)) {
      Callable<PasswordRotation.Result> action = () -> {
        gate.await(10,TimeUnit.SECONDS);
        return rotation.change(actor,session,password,UUID.randomUUID().toString());
      };
      var first = workers.submit(action);
      var second = workers.submit(action);
      if (!Set.of(first.get(),second.get()).equals(Set.of(PasswordRotation.Result.CHANGED,PasswordRotation.Result.DENIED)))
        throw new AssertionError();
    }
    if (store.authority().isCurrent(actor,session)) throw new AssertionError();
    System.out.println("PASS concurrent password rotation, single winner and retired caller");
    var ids = db.queryForList("""
        select user_id from nexa_auth_candidate.accounts
        where phone_e164 in ('+12025550151','+12025550152') order by user_id
        """,UUID.class);
    var pair = new AccountPair(ids.getFirst(),ids.getLast());
    new PostgresRelationshipWriter(db,manager,store::lockCurrentSession).unfriend(pair);
    System.out.println("Applied internal A/B unfriend");
  }
}
