package com.nexa.chat.backend.auth;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.time.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@Testcontainers
class AccountChallengesPostgresTest {
  @Container static final PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:16.16-alpine");
  static JdbcTemplate db;
  static AccountChallenges service;
  static String secret;
  UUID id=UUID.randomUUID(),session=UUID.randomUUID();
  String phone="+12025550151",password=UUID.randomUUID().toString();
  VerifiedCaller user;

  @BeforeAll static void init() throws Exception {
    var ds=new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());
    var tm=new DataSourceTransactionManager(ds);
    db=new JdbcTemplate(ds);
    db.execute("create table users(id uuid primary key)");
    db.execute("create table conversation_members(user_id uuid references users, role text, status text)");
    db.execute("create table group_invitations(inviter_user_id uuid references users,invitee_user_id uuid,status text,responded_at timestamptz)");
    db.execute("create table p2_message_requests(sender uuid references users,recipient uuid,retired boolean)");
    db.execute("create schema nexa_relationship_candidate");
    db.execute("create table nexa_relationship_candidate.account_eligibility(user_id uuid references users,eligible boolean,revision bigint)");
    new ResourceDatabasePopulator(new ClassPathResource("auth-schema/schema-candidate.sql"),
        new ClassPathResource("v4-candidate/V20261219_401__account_preferences.sql"),new ClassPathResource("v4-candidate/V20261221_402__password_reauth.sql"),
        new ClassPathResource("package2/V20261222_502__accounts.sql")).execute(ds);
    for(String file:List.of("504__identity","508__account_grace","513__private_dispatch","516__recovery_intake")){
      var resource=new ClassPathResource("package2/V20261222_"+file+".sql");
      db.execute(resource.getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }
    service=new AccountChallenges(db,new TransactionTemplate(tm),
        new PostgresAuthStore(ds,tm,Clock.systemUTC())::lockCurrentSession,(target,purpose,value)->secret=value,120);
  }

  @BeforeEach void seed(){
    db.execute("truncate users cascade");
    db.update("delete from p2_recovery_intake");
    db.update("insert into users values(?)",id);
    db.update("insert into nexa_auth_candidate.accounts(user_id,enabled,password_hash,phone_e164) values(?,true,?,?)",
        id,PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password),phone);
    db.update("insert into nexa_auth_candidate.sessions(id,user_id,created_at,absolute_expires_at) values(?,?,now(),now()+interval '1 hour')",session,id);
    user=VerifiedCaller.fromAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("fixture").header("alg","RS256")
        .subject(id.toString()).claim("sid",session.toString()).expiresAt(Instant.now().plusSeconds(300)).build(),List.of()));
    assertNotNull(user);
  }

  @Test void recoveryCannotConsumeFutureProof() {
    assertTrue(service.request(null,phone,null));
    assertEquals(1,db.update("update p2_account_challenge set created_at=clock_timestamp()+interval '30 seconds' where actor=?",id));
    assertFalse(service.consume(null,secret,UUID.randomUUID().toString()));
    assertTrue(db.queryForObject("select revoked_at is null from nexa_auth_candidate.sessions",Boolean.class));
    assertEquals(1,db.queryForObject("select count(*) from p2_account_challenge where actor=?",Integer.class,id));
  }

  @Test void recoveryRace() throws Exception {
    assertFalse(service.request(null,"+12025550159",null));
    assertTrue(service.request(null,phone,null));
    assertFalse(service.request(null,phone,null));
    assertFalse(service.consume(null,secret,"á".repeat(37)));
    var barrier=new CyclicBarrier(2);
    Callable<Boolean> attempt=()->{ barrier.await();return service.consume(null,secret,UUID.randomUUID().toString()); };
    try(var pool=Executors.newFixedThreadPool(2)){
      var results=pool.invokeAll(List.of(attempt,attempt));
      assertNotEquals(results.get(0).get(),results.get(1).get());
    }
    assertFalse(service.consume(null,secret,"different"));
    assertTrue(db.queryForObject("select revoked_at is not null from nexa_auth_candidate.sessions",Boolean.class));
  }

  @Test void changePhone(){
    String target="+12025550152";
    assertFalse(service.request(user,target,"wrong"));
    assertTrue(service.request(user,target,password));
    assertFalse(service.consume(null,secret,"different"));
    assertFalse(service.consume(user,secret,"+12025550153"));
    db.update("update p2_account_challenge set created_at=clock_timestamp()+interval '1 minute'");
    assertFalse(service.consume(user,secret,target));
    db.update("update p2_account_challenge set created_at=clock_timestamp()-interval '1 minute'");
    assertEquals(1,db.queryForObject("select count(*) from p2_account_challenge where actor=? and session_id=? and purpose='PHONE' and expires_at>clock_timestamp()",Integer.class,id,session));
    assertTrue(service.consume(user,secret,target));
    assertEquals(id,db.queryForObject("select user_id from nexa_auth_candidate.accounts where phone_e164=?",UUID.class,target));
    assertFalse(service.consume(user,secret,target));
    assertFalse(service.request(null,phone,null));
  }

  @Test void changePhoneWithUnmodifiedClock(){
    String target="+12025550152";
    assertFalse(service.request(user,target,"wrong"));
    assertTrue(service.request(user,target,password));
    assertFalse(service.consume(null,secret,"different"));
    assertFalse(service.consume(user,secret,"+12025550153"));
    assertTrue(service.consume(user,secret,target));
    assertEquals(id,db.queryForObject("select user_id from nexa_auth_candidate.accounts where phone_e164=?",UUID.class,target));
    assertFalse(service.consume(user,secret,target));
    assertFalse(service.request(null,phone,null));
  }

  @Test void expired(){
    assertTrue(service.request(null,phone,null));
    db.update("update p2_account_challenge set expires_at=clock_timestamp()");
    assertFalse(service.consume(null,secret,"different"));
  }

  @Test void intent(){
    var key=UUID.randomUUID();
    assertFalse(service.recordIntent(user,password,key,false));
    assertTrue(service.recordIntent(user,password,key,true));
    assertTrue(service.recordIntent(user,password,key,true));
    assertFalse(service.recordIntent(user,password,UUID.randomUUID(),true));
    assertTrue(db.queryForObject("select enabled from nexa_auth_candidate.accounts",Boolean.class));
  }

  @Test void recoveryAcknowledgementIndependentOfAccountAndDelivery() throws Exception {
    var ds=db.getDataSource();
    var tm=new DataSourceTransactionManager(ds);
    var mailbox=new ArrayBlockingQueue<String>(1);
    AccountVerificationProvider local=(target,purpose,value)->mailbox.add(value);
    var controller=new AccountChallengeController(db,tm,
        new PostgresAuthStore(ds,tm,Clock.systemUTC())::lockCurrentSession,local,120);
    try {
      var missing=controller.recover(new AccountChallengeController.Input("+12025550159",null,null,null,null));
      var present=controller.recover(new AccountChallengeController.Input(phone,null,null,null,null));
      assertEquals(202,present.getStatusCode().value());
      assertEquals(missing,present);
      assertEquals("no-store",present.getHeaders().getCacheControl());
      assertNull(present.getBody());
      String proof=mailbox.poll(5,TimeUnit.SECONDS);
      assertNotNull(proof);
      assertTrue(proof.matches("[A-Za-z0-9_-]{43}"));
      assertEquals(32,db.queryForObject("select octet_length(digest) from p2_account_challenge",Integer.class));
      assertTrue(service.consume(null,proof,UUID.randomUUID().toString()));
    } finally { controller.stop(); }
  }

  @Test void persistentPasswordBudgetAndRetiredSessionDenyPhone() {
    for(int n=0;n<5;n++) assertFalse(service.request(user,"+12025550152","wrong"));
    assertFalse(service.request(user,"+12025550152",password));
    assertEquals(5,db.queryForObject("select attempts from v4_password_attempts",Integer.class));
    db.update("update v4_password_attempts set until_at=clock_timestamp()-interval '1 minute'");
    assertTrue(service.request(user,"+12025550152",password));
    db.update("update nexa_auth_candidate.sessions set revoked_at=clock_timestamp()");
    assertFalse(service.consume(user,secret,"+12025550152"));
    assertEquals(phone,db.queryForObject("select phone_e164 from nexa_auth_candidate.accounts",String.class));
  }

  @Test void takenPhoneRollsBackWithoutRetiringOriginalCredential() {
    UUID other=UUID.randomUUID();
    db.update("insert into users values(?)",other);
    db.update("insert into nexa_auth_candidate.accounts(user_id,enabled,password_hash,phone_e164) select ?,true,password_hash,? from nexa_auth_candidate.accounts where user_id=?",other,"+12025550152",id);
    assertTrue(service.request(user,"+12025550152",password));
    assertThrows(org.springframework.dao.DuplicateKeyException.class,
        ()->service.consume(user,secret,"+12025550152"));
    assertEquals(id,db.queryForObject("select user_id from nexa_auth_candidate.accounts where phone_e164=?",UUID.class,phone));
    assertTrue(db.queryForObject("select revoked_at is null from nexa_auth_candidate.sessions",Boolean.class));
  }

  private AccountChallenges at(Instant instant){
    var ds=db.getDataSource();
    var tm=new DataSourceTransactionManager(ds);
    return new AccountChallenges(db,new TransactionTemplate(tm),
        new PostgresAuthStore(ds,tm,Clock.systemUTC())::lockCurrentSession,(x,y,z)->{},120,Clock.fixed(instant,ZoneOffset.UTC));
  }

  @Test void graceFencesOwnershipAndFinalizesAtThirtyDays() {
    var key=UUID.randomUUID();
    var now=Instant.parse("2026-01-01T00:00:00Z");
    db.update("insert into conversation_members values(?,'OWNER','ACTIVE')",id);
    assertFalse(at(now).beginGrace(user,password,key,true));
    db.update("update conversation_members set role='MEMBER'");
    db.update("insert into nexa_relationship_candidate.account_eligibility values(?,true,1)",id);
    db.update("insert into p2_identity_codes(digest,issuer,expires_at) values(?,?,now()+interval '5 minutes')",new byte[32],id);
    assertTrue(service.request(null,phone,null));
    assertTrue(at(now).beginGrace(user,password,key,true));
    assertFalse(service.consume(null,secret,UUID.randomUUID().toString()));
    assertTrue(db.queryForObject("select revoked_at is not null from nexa_auth_candidate.sessions",Boolean.class));
    assertTrue(db.queryForObject("select retired_at is not null from p2_identity_codes",Boolean.class));
    assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->db.update("update conversation_members set role='OWNER'"));
    var due=now.plus(Duration.ofDays(30));
    assertEquals(0,at(due.minusSeconds(1)).finalizeDue());
    assertFalse(at(due).cancelGrace(id,key,password));
    assertEquals(1,at(due).finalizeDue());
    assertEquals(0,at(due).finalizeDue());
    assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->db.update("update nexa_auth_candidate.accounts set enabled=true"));
  }

  @Test void cancellationWinsOnceWithoutRestoringSession() throws Exception {
    var key=UUID.randomUUID();
    var now=Instant.now();
    assertTrue(at(now).beginGrace(user,password,key,true));
    assertFalse(at(now.plusSeconds(1)).cancelGrace(id,key,"wrong"));
    var start=new CyclicBarrier(2);
    Callable<Boolean> cancel=()->{start.await();return at(now.plusSeconds(1)).cancelGrace(id,key,password);};
    try(var pool=Executors.newFixedThreadPool(2)){
      var results=pool.invokeAll(List.of(cancel,cancel));
      assertNotEquals(results.get(0).get(),results.get(1).get());
    }
    assertEquals(0,at(now.plus(Duration.ofDays(31))).finalizeDue());
    assertTrue(db.queryForObject("select revoked_at is not null from nexa_auth_candidate.sessions",Boolean.class));
  }

  @Test void failedDispatchInvalidatesProof() {
    var ds=db.getDataSource();
    var tm=new DataSourceTransactionManager(ds);
    var outage=new AccountChallenges(db,new TransactionTemplate(tm),
        new PostgresAuthStore(ds,tm,Clock.systemUTC())::lockCurrentSession,
        (x,y,z)->{secret=z;throw new IllegalStateException(z);},120);
    var failure=assertThrows(IllegalStateException.class,()->outage.request(null,phone,null));
    assertEquals("Verification unavailable",failure.getMessage());
    assertFalse(service.consume(null,secret,UUID.randomUUID().toString()));
    assertTrue(service.request(null,phone,null));
  }

  @Test void durablePrivateDispatch() {
    var ds=db.getDataSource();
    var tm=new DataSourceTransactionManager(ds);
    var tx=new TransactionTemplate(tm);
    byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);
    var outbox=new PrivateDispatch(db,tx,key);
    var api=new AccountChallenges(db,tx,new PostgresAuthStore(ds,tm,Clock.systemUTC())::lockCurrentSession,outbox,120);
    assertTrue(api.request(null,phone,null));
    assertFalse(api.request(null,phone,null));
    assertFalse(outbox.dispatchOne((target,purpose,value)->{throw new IllegalStateException();}));
    assertFalse(outbox.dispatchOne((target,purpose,value)->fail()));
    assertEquals(1,db.queryForObject("select attempts from p2_private_dispatch",Integer.class));
    db.update("update p2_private_dispatch set available_at=clock_timestamp()");
    assertThrows(IllegalStateException.class,()->new PrivateDispatch(db,tx,new byte[32]).dispatchOne((x,y,z)->fail()));
    assertTrue(new PrivateDispatch(db,tx,key).dispatchOne((target,purpose,value)->{
      assertEquals("RESET",purpose);assertTrue(phone.equals(target));secret=value;
    }));
    assertTrue(api.consume(null,secret,UUID.randomUUID().toString()));
    assertFalse(api.consume(null,secret,UUID.randomUUID().toString()));
    assertEquals(0,db.queryForObject("select count(*) from p2_private_dispatch",Integer.class));
  }

  @Test void cancelDisabledByPhoneOnlyWithProof(){
    var operation=UUID.randomUUID();
    assertTrue(service.beginGrace(user,password,operation,true));
    assertFalse(service.cancelByPhone(phone,UUID.randomUUID(),password));
    assertFalse(service.cancelByPhone(phone,operation,"wrong-password"));
    assertTrue(service.cancelByPhone(phone,operation,password));
    assertFalse(service.cancelByPhone(phone,operation,password));
    assertFalse(db.queryForObject("select enabled from nexa_auth_candidate.accounts where user_id=?",Boolean.class,id));
    assertEquals(0,db.queryForObject("select count(*) from nexa_auth_candidate.sessions where revoked_at is null",Integer.class));
  }

  @Test void encryptedIntakeSurvivesRestartAndCompetingWorkers() throws Exception {
    var ds=db.getDataSource();
    var tm=new DataSourceTransactionManager(ds);
    var tx=new TransactionTemplate(tm);
    byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);
    var first=new PrivateDispatch(db,tx,key);
    assertTrue(first.submit(phone));
    assertTrue(first.submit(phone));
    assertEquals(1,db.queryForObject("select count(*) from p2_recovery_intake",Integer.class));
    assertFalse(db.queryForObject("select position(convert_to(?,'UTF8') in sealed)>0 from p2_recovery_intake",Boolean.class,phone));
    assertThrows(IllegalStateException.class,()->new PrivateDispatch(db,tx,new byte[32]).admitOne(service));
    var gate=new CyclicBarrier(2);
    Callable<Boolean> worker=()->{
      var outbox=new PrivateDispatch(db,tx,key);
      var api=new AccountChallenges(db,tx,new PostgresAuthStore(ds,tm,Clock.systemUTC())::lockCurrentSession,outbox,120);
      gate.await(5,TimeUnit.SECONDS);
      return outbox.admitOne(api);
    };
    try(var pool=Executors.newFixedThreadPool(2)){
      var left=pool.submit(worker);
      var right=pool.submit(worker);
      assertNotEquals(left.get(10,TimeUnit.SECONDS),right.get(10,TimeUnit.SECONDS));
    }
    assertEquals(0,db.queryForObject("select count(sealed) from p2_recovery_intake",Integer.class));
    assertEquals(1,db.queryForObject("select count(*) from p2_private_dispatch",Integer.class));
    assertTrue(first.dispatchOne((target,purpose,value)->secret=value));
    assertTrue(service.consume(null,secret,UUID.randomUUID().toString()));
  }

  @Test void anonymousIntakeExpiresAndRejectsOverloadBeforeLookup(){
    byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);
    var tx=new TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()));
    var queue=new PrivateDispatch(db,tx,key);
    assertTrue(queue.submit(phone));
    db.update("update p2_recovery_intake set received=clock_timestamp()-interval '181 seconds'");
    assertFalse(queue.admitOne(service));
    assertEquals(0,db.queryForObject("select count(*) from p2_account_challenge",Integer.class));
    db.update("insert into p2_recovery_intake(target) select decode(repeat(md5(i::text),2),'hex') from generate_series(1,64) i");
    assertFalse(queue.submit(phone));
    assertFalse(queue.submit("+12025550159"));
  }
}
