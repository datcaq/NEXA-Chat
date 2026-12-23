package com.nexa.chat.backend;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Internal probes are intentionally outside proxy ingress. No user-selected metric tags. */
@Component
@Profile("serving-candidate")
@Order(-150)
final class ServingGuard extends OncePerRequestFilter {
  private final JdbcTemplate db;
  private final Environment env;
  private final Path media;
  private final long reserve;
  private final int window;
  private final Map<String,Integer> limits=new HashMap<>();
  private final Map<String,LongAdder> counters=new ConcurrentHashMap<>();

  ServingGuard(JdbcTemplate db,Environment env){
    this.db=db;
    this.env=env;
    if(env.getActiveProfiles().length!=1 || env.getProperty("nexa.premium.lab.enabled",Boolean.class,false))
      throw new IllegalStateException("Serving requires an exclusive profile");
    media=Path.of(env.getRequiredProperty("nexa.serving.media"));
    reserve=env.getRequiredProperty("nexa.serving.reserve",Long.class);
    window=env.getRequiredProperty("nexa.serving.window",Integer.class);
    if(!media.isAbsolute() || reserve<1 || window<1 || window>3600) throw new IllegalStateException("Invalid serving limits");
    for(String k:List.of("auth","inbox","history","send","progress","reaction","upload","download","socket","subscribe","other")){
      int limit=env.getRequiredProperty("nexa.serving.limit."+k,Integer.class);
      if(limit<1) throw new IllegalStateException("Invalid rate");
      limits.put(k,limit);
    }
  }
  private boolean metricsAuthorized(HttpServletRequest request) {
    var values=request.getHeaders("Authorization");
    if (!values.hasMoreElements()) return false;
    String value=values.nextElement();
    if (values.hasMoreElements() || !value.matches("Bearer [a-f0-9]{64}")) return false;
    try {
      String expected=Files.readString(Path.of("/run/secrets/tv3_metrics")).strip();
      return expected.matches("[a-f0-9]{64}") && MessageDigest.isEqual(
          expected.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
          value.substring(7).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    } catch (IOException missing) {
      return false;
    }
  }

  private boolean ready() throws Exception {
    if (env.getProperty("nexa.groups.lifecycle-candidate.enabled",Boolean.class,false)
        && !Boolean.TRUE.equals(db.queryForObject(
            "select to_regclass('public.group_candidate_owner_transfers') is not null",Boolean.class)))
      return false;
    if(!Boolean.TRUE.equals(db.queryForObject("""
        select exists(select 1 from serving_revision where version=1)
          and to_regclass('public.direct_text_messages') is not null
          and to_regclass('public.group_candidate_text_messages') is not null
          and to_regclass('public.group_candidate_membership_periods') is not null
          and to_regclass('nexa_auth_candidate.accounts') is not null
          and to_regclass('public.premium_read_cursor') is not null
          and to_regclass('public.serving_rate') is not null
          and not pg_is_in_recovery()
        """,Boolean.class))) return false;
    if(!Files.isDirectory(media,LinkOption.NOFOLLOW_LINKS) || Files.getFileStore(media).getUsableSpace()<reserve) return false;
    var probe=Files.createTempFile(media,"ready-",".tmp");
    Files.delete(probe);
    if(env.getRequiredProperty("NEXA_AUTH_ISSUER").isBlank()) return false;
    for(String key:List.of("NEXA_PREMIUM_INBOX_CURSOR_KEY","NEXA_MESSAGING_DIRECT_REST_CURSOR_KEY","NEXA_MESSAGING_GROUP_CANDIDATE_CURSOR_KEY"))
      if(Base64.getDecoder().decode(env.getRequiredProperty(key)).length<32) return false;
    URI uri=URI.create(env.getRequiredProperty("NEXA_AUTH_JWK_SET_URI"));
    if(!"https".equals(uri.getScheme())) return false;
    var connection=(HttpURLConnection)uri.toURL().openConnection();
    connection.setConnectTimeout(1500);
    connection.setReadTimeout(1500);
    connection.setInstanceFollowRedirects(false);
    try(var in=connection.getInputStream()){
      var keys=new com.fasterxml.jackson.databind.ObjectMapper().readTree(in.readNBytes(65536)).path("keys");
      for(var key:keys) if(env.getRequiredProperty("NEXA_AUTH_SIGNING_KID").equals(key.path("kid").asText())
          && "RSA".equals(key.path("kty").asText()) && "RS256".equals(key.path("alg").asText())
          && !key.path("e").asText().isEmpty() && key.path("n").asText().length()>=342) return true;
      return false;
    } finally { connection.disconnect(); }
  }
  String retrySeconds(){return Integer.toString(window);}
  static String classify(String path,String method){
    if(path.startsWith("/api/v1/auth/")) return "auth";
    if(path.equals("/realtime")) return "socket";
    if(path.startsWith("/realtime/")) return "subscribe";
    if(path.contains("/inbox")) return "inbox";
    if(path.contains("read-cursor") || path.contains("delivery")) return "progress";
    if(path.contains("reaction")) return "reaction";
    boolean get="GET".equals(method);
    if(path.contains("media") || path.contains("attachments") || path.contains("uploads") || path.contains("avatar"))
      return get?"download":"upload";
    if(path.contains("messages") || path.contains("history")) return get?"history":"send";
    return "other";
  }
  private void count(String key){counters.computeIfAbsent(key,k->new LongAdder()).increment();}
  boolean allow(String operation,String identity)throws Exception{
    byte[] digest=MessageDigest.getInstance("SHA-256").digest(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    return !db.queryForList("""
      insert into serving_rate(subject,action,bucket,hits)
      values(?,?,floor(extract(epoch from statement_timestamp())/?)::bigint,1)
      on conflict(subject,action) do update set bucket=excluded.bucket,
        hits=case when serving_rate.bucket<>excluded.bucket then 1 else serving_rate.hits+1 end
      where serving_rate.bucket<>excluded.bucket or serving_rate.hits<?
      returning hits
      """,Integer.class,digest,operation,window,limits.get(operation)).isEmpty();
  }
  @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
      throws ServletException,IOException {
    String path=req.getServletPath();
    String op=classify(path,req.getMethod());
    count("requests");
    res.setHeader("X-Request-Id",UUID.randomUUID().toString());
    try {
      if(path.startsWith("/internal/")){
        res.setHeader("Cache-Control","no-store");
        if(req.getHeader("Forwarded")!=null || req.getHeader("X-Forwarded-For")!=null || req.getHeader("X-Nexa-Source")!=null || !"GET".equals(req.getMethod()) || !InetAddress.getByName(req.getRemoteAddr()).isLoopbackAddress()){
          res.setStatus(404);return;
        }
        if(path.equals("/internal/ready")){
          res.setStatus(ready()?204:503);return;
        }
        if(path.equals("/internal/metrics")){
          if (!metricsAuthorized(req)) {res.setStatus(404);return;}
          res.setContentType("text/plain");
          var out=res.getWriter();
          if(db.getDataSource() instanceof com.zaxxer.hikari.HikariDataSource pool)
            out.println("pool_active "+pool.getHikariPoolMXBean().getActiveConnections());
          out.println("media_available_bytes "+Files.getFileStore(media).getUsableSpace());
          counters.forEach((k,v)->out.println(k+" "+v.sum()));
          return;
        }
        res.setStatus(404);return;
      }
      if(path.startsWith("/api/lab/")){res.setStatus(404);return;}
      // Never trust arbitrary X-Forwarded-For. The ingress overwrites this header on its private network.
      String source=req.getRemoteAddr();
      if(env.getProperty("nexa.serving.trust-proxy",Boolean.class,false)){
        source=req.getHeader("X-Nexa-Source");
        if(source==null || !source.matches("[0-9a-fA-F:.]{2,45}")) {res.setStatus(403);return;}
      }
      if(!allow(op,"source:"+source)){
        res.setStatus(429);
        res.setHeader("Retry-After",Integer.toString(window));
        res.setHeader("Cache-Control","no-store");
        res.setContentType("application/json");
        res.getWriter().write("{\"code\":\"RATE_LIMITED\"}");
        return;
      }
      if(ThreadLocalRandom.current().nextInt(256)==0)
        db.update("delete from serving_rate where bucket<floor(extract(epoch from statement_timestamp())/?)-2",window);
    } catch(Exception problem){
      count("dependency_failure");res.setStatus(503);res.setHeader("Cache-Control","no-store");return;
    }
    try {chain.doFilter(req,res);}
    finally {
      count("http_"+res.getStatus());
      if(op.equals("socket")) count("socket_attempt");
      if(op.equals("upload") && res.getStatus()>=400) count("upload_failure");
    }
  }
}
