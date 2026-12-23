package com.nexa.chat.backend.messaging;

import java.net.URI;
import java.time.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Internal only. Supply server configuration and enforce a current participant check on every issue. */
final class TurnLease {
  record Lease(List<URI> urls,String username,String credential,Instant issuedAt,Instant expiresAt) {
    @Override public String toString() { return "Lease[redacted]"; }
  }
  interface Admission {
    boolean authorizeAndCharge(UUID participant,UUID session,UUID call);
  }
  private final List<URI> urls;
  private final byte[] key;
  private final Clock clock;
  private final Duration ttl;
  private final Admission gate;
  TurnLease(List<URI> urls,byte[] secret,Clock clock,Duration ttl,Admission gate) {
    this.urls=List.copyOf(urls);
    if(secret.length<32 || ttl.getSeconds()<1 || ttl.compareTo(Duration.ofMinutes(10))>0
        || urls.stream().noneMatch(u->"turns".equals(u.getScheme()))
        || urls.stream().anyMatch(u->!u.toASCIIString().matches("(stun|turns):[A-Za-z0-9.-]+:[1-9][0-9]{0,4}")
           || Integer.parseInt(u.toString().substring(u.toString().lastIndexOf(':')+1))>65535))
      throw new IllegalArgumentException();
    this.clock=clock; this.ttl=ttl.compareTo(Duration.ofSeconds(90))>0 ? Duration.ofSeconds(90) : ttl; this.gate=Objects.requireNonNull(gate); key=secret.clone();
  }
  Lease issue(UUID participant,UUID session,UUID call,Instant sessionExpiry) throws java.security.GeneralSecurityException {
    if(!clock.instant().isBefore(sessionExpiry) || !gate.authorizeAndCharge(participant,session,call)) throw new SecurityException();
    var now=clock.instant();
    var expires=Instant.ofEpochSecond(Math.min(sessionExpiry.getEpochSecond(),now.plus(ttl).getEpochSecond()));
    if(!expires.isAfter(now)) throw new SecurityException();
    var username=expires.getEpochSecond()+":"+UUID.randomUUID();
    var mac=Mac.getInstance("HmacSHA1");
    mac.init(new SecretKeySpec(key,"HmacSHA1"));
    return new Lease(urls,username,Base64.getEncoder().encodeToString(mac.doFinal(username.getBytes(
        java.nio.charset.StandardCharsets.US_ASCII))),now,expires);
  }
}
