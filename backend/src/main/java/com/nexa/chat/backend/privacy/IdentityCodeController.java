package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.groups.GroupDirectory;
import java.security.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static com.nexa.chat.backend.privacy.ContactsFailure.*;

@RestController
@org.springframework.context.annotation.Profile("serving-candidate & !direct-disposable-test & !production & !prod")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name={"nexa.premium.serving.enabled","nexa.package2.isolated","nexa.package2.qr.enabled"},havingValue="true")
@RequestMapping("/api/v1/identity-codes")
class IdentityCodeController {
  private static final SecureRandom RNG = new SecureRandom();
  private final JdbcTemplate db;
  private final GroupDirectory directory;
  private final ContactsService contacts;
  private final int ttl;

  IdentityCodeController(JdbcTemplate db, GroupDirectory directory, ContactsService contacts,
      org.springframework.core.env.Environment env) {
    this.db=db; this.directory=directory; this.contacts=contacts;
    ttl=env.getRequiredProperty("nexa.package2.qr.ttl-seconds",Integer.class);
    if(ttl!=300) throw new IllegalArgumentException("QR TTL must be 300 seconds");
  }

  static String opaque() {
    byte[] value=new byte[32];
    RNG.nextBytes(value);
    return "nexa.identity.v1."+Base64.getUrlEncoder().withoutPadding().encodeToString(value);
  }

  static byte[] digest(String value) {
    if(value==null || !value.matches("nexa[.]identity[.]v1[.][A-Za-z0-9_-]{43}")) throw NOT_FOUND.error();
    try { return MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.US_ASCII)); }
    catch(NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
  }

  private VerifiedCaller actor(Authentication auth) {
    var actor=VerifiedCaller.fromAuthentication(auth);
    if(actor==null || !actor.withinTokenLifetime()) throw UNAUTHENTICATED.error();
    return actor;
  }

  @Transactional
  @PostMapping
  public ResponseEntity<?> issue(Authentication auth) {
    var a=actor(auth);
    directory.requireExistingUser(a.userId(),a.sessionId());
    db.queryForObject("select id from users where id=? for update",UUID.class,a.userId());
    db.update("update p2_identity_codes set retired_at=clock_timestamp() where issuer=? and retired_at is null",a.userId());
    String code=opaque();
    var expiry=db.queryForObject("""
        insert into p2_identity_codes(digest,issuer,issuing_session,expires_at)
        values(?,?,?,statement_timestamp()+make_interval(secs=>?))
        returning floor(extract(epoch from expires_at)*1000)::bigint
        """,Long.class,digest(code),a.userId(),a.sessionId(),ttl);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("opaque",code,"expiresAt",expiry));
  }

  @Transactional
  @PostMapping("/verify")
  public ResponseEntity<?> verify(Authentication auth,@RequestBody Map<String,Object> input) {
    return resolve(auth,input,false);
  }

  @Transactional
  @PostMapping("/preview")
  public ResponseEntity<?> preview(Authentication auth,@RequestBody Map<String,Object> input) {
    return resolve(auth,input,true);
  }

  private ResponseEntity<?> resolve(Authentication auth,Map<String,Object> input,boolean preview) {
    var a=actor(auth);
    if(input.size()!=1 || !(input.get("opaque") instanceof String value)) throw INVALID_REQUEST.error();
    byte[] key=digest(value);
    UUID peer=db.queryForList("select issuer from p2_identity_codes where digest=?",UUID.class,key)
        .stream().findFirst().orElseThrow(NOT_FOUND::error);
    contacts.verifyQrViewer(a,peer);
    var expiry=db.queryForList("""
        select floor(extract(epoch from expires_at)*1000)::bigint from p2_identity_codes q
        where digest=? and issuer=? and retired_at is null and issued_at<=clock_timestamp()
        and expires_at>greatest(transaction_timestamp(),clock_timestamp())
        and exists(select 1 from nexa_auth_candidate.sessions s
          join nexa_auth_candidate.accounts a using(user_id)
          where s.id=q.issuing_session and s.user_id=q.issuer and a.enabled
            and s.revoked_at is null and s.absolute_expires_at>clock_timestamp())
        for share of q
        """,Long.class,key,peer).stream().findFirst().orElseThrow(NOT_FOUND::error);
    var response=ResponseEntity.ok().cacheControl(CacheControl.noStore());
    // Project only the same public name as an authorized contacts search.
    if(preview) return response.body(Map.of("peer",peer,"expiresAt",expiry,
        "displayName",contacts.person(peer).displayName()));
    return response.body(Map.of("peer",peer,"expiresAt",expiry));
  }

  @Transactional
  @DeleteMapping
  public ResponseEntity<Void> revoke(Authentication auth) {
    var a=actor(auth);
    directory.requireExistingUser(a.userId(),a.sessionId());
    db.queryForObject("select id from users where id=? for update",UUID.class,a.userId());
    db.update("update p2_identity_codes set retired_at=clock_timestamp() where issuer=? and retired_at is null",a.userId());
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @ExceptionHandler(Problem.class)
  ResponseEntity<?> error(Problem p) {
    return ResponseEntity.status(p.failure.status).cacheControl(CacheControl.noStore()).body(Map.of("code",p.failure.code()));
  }
}
