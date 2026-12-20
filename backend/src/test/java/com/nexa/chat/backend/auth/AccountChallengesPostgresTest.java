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

  @BeforeAll static void init(){
    var ds=new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());
    var tm=new DataSourceTransactionManager(ds);
    db=new JdbcTemplate(ds);
    db.execute("create table users(id uuid primary key)");
    new ResourceDatabasePopulator(new ClassPathResource("auth-schema/schema-candidate.sql"),
        new ClassPathResource("v4-candidate/V20261219_401__account_preferences.sql"),new ClassPathResource("v4-candidate/V20261221_402__password_reauth.sql"),
        new ClassPathResource("package2/V20261222_502__accounts.sql")).execute(ds);
    service=new AccountChallenges(db,new TransactionTemplate(tm),
        new PostgresAuthStore(ds,tm,Clock.systemUTC())::lockCurrentSession,(target,purpose,value)->secret=value,120);
  }

  @BeforeEach void seed(){
    db.execute("truncate users cascade");
    db.update("insert into users values(?)",id);
    db.update("insert into nexa_auth_candidate.accounts(user_id,enabled,password_hash,phone_e164) values(?,true,?,?)",
        id,PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password),phone);
    db.update("insert into nexa_auth_candidate.sessions(id,user_id,created_at,absolute_expires_at) values(?,?,now(),now()+interval '1 hour')",session,id);
    user=VerifiedCaller.fromAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("fixture").header("alg","RS256")
        .subject(id.toString()).claim("sid",session.toString()).expiresAt(Instant.now().plusSeconds(300)).build(),List.of()));
    assertNotNull(user);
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
}
