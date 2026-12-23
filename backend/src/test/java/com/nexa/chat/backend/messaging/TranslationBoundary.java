package com.nexa.chat.backend.messaging;

import java.util.*;
import java.time.Duration;
import java.util.concurrent.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.Authentication;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import com.nexa.chat.backend.messaging.RecipientProgress.Target;

/** Internal only. No configured remote provider, content logging or retention. */
final class TranslationBoundary {
  interface Budget { boolean acquire(UUID account); }
  interface Retention { void finished(UUID account, UUID operation); }
  record Result(String text) {
    @Override public String toString() { return "Translation[redacted]"; }
  }
  private final InboxHost host;
  private final TranslationProvider provider;
  private final Set<Locale> languages;
  private final Budget budget;
  private final ExecutorService executor;
  private final Retention retention;
  private final long timeout;

  TranslationBoundary(InboxHost host, TranslationProvider provider, Set<Locale> languages,
      Budget budget,ExecutorService executor,Retention retention,Duration limit) {
    this.host=host;
    this.provider=provider;
    this.languages=Set.copyOf(languages);
    this.budget=budget;
    this.executor=executor;
    this.retention=retention;
    timeout=limit.toMillis();
    if (timeout<=0) throw new IllegalArgumentException();
  }
  private record Source(UUID account,String body) {
    @Override public String toString() { return "Source[redacted]"; }
  }

  private Source lookup(Authentication auth,Target scope,UUID message) {
    return host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      boolean group=row.type().equals("GROUP");
      String table=group?"group_candidate_text_messages":"direct_text_messages";
      String sql="with visible as ("+RecipientProgress.visible(row)+") select m.payload from "+table
          +" m join visible v on m.id=v.id where v.id=:message"
          +(group?"":" and to_jsonb(m)->>'media_items' is null");
      var body=new NamedParameterJdbcTemplate(host.storage()).queryForList(sql,
          RecipientProgress.params(actor,row).addValue("message",message),String.class)
          .stream().findFirst().orElseThrow(NOT_FOUND::failure);
      return new Source(actor,body);
    });
  }

  Result translate(Authentication auth,Target scope,UUID message,Locale language,boolean consent) {
    if (!consent || language==null || !languages.contains(language)) throw INVALID_REQUEST.failure();
    if (!provider.available()) throw new UnsupportedOperationException("Translation disabled");
    var source=lookup(auth,scope,message);
    if (!budget.acquire(source.account())) throw new RejectedExecutionException("Translation rate limit");
    UUID operation=UUID.randomUUID();
    Future<String> pending=null;
    String translated;
    try {
      pending=executor.submit(()->provider.translate(source.body(),language));
      translated=pending.get(timeout,TimeUnit.MILLISECONDS);
      if(translated==null || translated.isBlank() || translated.equals(source.body()))
        throw new IllegalStateException("Translation unavailable");
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Translation interrupted");
    } catch (TimeoutException|ExecutionException|RejectedExecutionException error) {
      throw new IllegalStateException("Translation unavailable");
    } finally {
      if (pending!=null) pending.cancel(true);
      retention.finished(source.account(),operation);
    }
    if (!lookup(auth,scope,message).equals(source)) throw NOT_FOUND.failure();
    return new Result(translated);
  }
}
