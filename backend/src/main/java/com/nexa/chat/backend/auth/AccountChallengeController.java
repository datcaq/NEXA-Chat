package com.nexa.chat.backend.auth;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.util.UUID;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("serving-candidate & !production & !prod")
@ConditionalOnProperty(name={"nexa.package2.accounts.enabled","nexa.package2.isolated","nexa.premium.serving.enabled"},havingValue="true")
@RequestMapping(value="/api/v1",consumes=MediaType.APPLICATION_JSON_VALUE)
final class AccountChallengeController {
  private final AccountChallenges service;
  private final PrivateDispatch durable;
  // Only for in-process test providers. The isolated runtime uses PostgreSQL.
  private final ThreadPoolExecutor dispatch = new ThreadPoolExecutor(
      1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(64),
      Thread.ofPlatform().daemon().name("account-challenge").factory());

  @jakarta.annotation.PreDestroy void stop() { dispatch.shutdownNow(); }
  AccountChallengeController(JdbcTemplate db,PlatformTransactionManager manager,TransactionSessionFence fence,
      AccountVerificationProvider provider,@Value("${nexa.package2.accounts.ttl-seconds}") int lifetime) {
    durable=provider instanceof PrivateDispatch outbox ? outbox : null;
    service=new AccountChallenges(db,new TransactionTemplate(manager),fence,provider,lifetime);
  }

  record Input(String phone,String password,String token,UUID operationId,Boolean confirmed) {
    @Override public String toString(){return "AccountInput[redacted]";}
  }

  private static ResponseEntity<Void> response(int status) {
    return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).build();
  }

  @PostMapping("/auth/recovery/request")
  ResponseEntity<Void> recover(@RequestBody Input input) {
    if (!AccountChallenges.canonical(input.phone())) return response(400);
    String phone=input.phone();
    if(durable!=null)return response(durable.submit(phone)?202:503);
    try {
      dispatch.execute(()->{
        try { service.request(null,phone,null); }
        catch(RuntimeException unavailable) { /* Never log verification data or exception content. */ }
      });
    } catch (RejectedExecutionException saturated) {
      return response(503);
    }
    return response(202);
  }

  @org.springframework.scheduling.annotation.Scheduled(fixedDelay=500,initialDelay=1000)
  void admitRecovery(){
    if(durable==null)return;
    try{
      for(int i=0;i<8 && durable.admitOne(service);i++){ /* bounded batch */ }
    }catch(RuntimeException unavailable){
      // Failed transaction retains the ciphertext. Do not expose provider or SQL details.
    }
  }

  @PostMapping("/auth/deletion/cancel")
  ResponseEntity<Void> cancel(@RequestBody Input input) {
    return response(service.cancelByPhone(input.phone(),input.operationId(),input.password())?204:400);
  }

  @PostMapping("/auth/recovery/reset")
  ResponseEntity<Void> reset(@RequestBody Input input) {
    return response(service.consume(null,input.token(),input.password())?204:400);
  }

  @PostMapping("/users/me/phone/request")
  ResponseEntity<Void> start(Authentication auth,@RequestBody Input input) {
    var actor=VerifiedCaller.fromAuthentication(auth);
    if(actor==null) return response(401);
    return response(service.request(actor,input.phone(),input.password())?202:400);
  }

  @PostMapping("/users/me/phone/confirm")
  ResponseEntity<Void> confirm(Authentication auth,@RequestBody Input input) {
    var actor=VerifiedCaller.fromAuthentication(auth);
    if(actor==null) return response(401);
    return response(service.consume(actor,input.token(),input.phone())?204:400);
  }

  @org.springframework.scheduling.annotation.Scheduled(fixedDelay=60000,initialDelay=60000)
  void graceWorker(){
    service.finalizeDue();
  }

  @PostMapping("/users/me/deletion-requests")
  ResponseEntity<Void> intent(Authentication auth,@RequestBody Input input) {
    var actor=VerifiedCaller.fromAuthentication(auth);
    if(actor==null) return response(401);
    return response(service.beginGrace(actor,input.password(),input.operationId(),
        Boolean.TRUE.equals(input.confirmed()))?202:400);
  }

  @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
  ResponseEntity<Void> conflict(){return response(400);}

  @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
  ResponseEntity<Void> malformed(){return response(400);}

  @ExceptionHandler({RuntimeException.class})
  ResponseEntity<Void> unavailable(){return response(503);}
}
