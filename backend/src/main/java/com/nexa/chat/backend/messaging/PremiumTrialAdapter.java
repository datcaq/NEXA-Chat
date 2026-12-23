package com.nexa.chat.backend.messaging;

import java.io.IOException;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;

/** Opt-in disposable transport tests only. No new authority or storage. */
@RestController
@Profile("direct-disposable-test & !serving-candidate & !production & !prod")
@ConditionalOnProperty(prefix="nexa.premium.lab",name={"enabled","wire-trial"},havingValue="true")
@RequestMapping("/api/v1/{lane:conversations|groups}/{room}")
final class PremiumTrialAdapter extends PremiumRoutes {
  PremiumTrialAdapter(PremiumLab runtime) { super(runtime); }
  @PutMapping("/messages/{id}/delivery")
  ResponseEntity<?> delivery(Authentication a,@PathVariable Map<String,String> path,HttpServletRequest req) throws IOException {
    var s=scope(a,path,req);
    if(s.group()) throw NOT_FOUND.failure();
    return runtime.delivery(a,s.room(),s.lineage(),s.revision(),path.get("id"),req);
  }

  @GetMapping("/messages/{id}/receipt")
  ResponseEntity<?> evidence(Authentication a,@PathVariable Map<String,String> path,HttpServletRequest req) {
    var s=scope(a,path,req);
    if(s.group()) throw NOT_FOUND.failure();
    return runtime.history(a,s.room(),s.lineage(),s.revision(),path.get("id"));
  }

}

abstract class PremiumRoutes {
  final PremiumRuntime runtime;
  PremiumRoutes(PremiumRuntime runtime) { this.runtime=runtime; }

  static String header(HttpServletRequest request,String key) {
    var values=Collections.list(request.getHeaders(key));
    if (values.size()!=1 || values.getFirst().isBlank()) throw INVALID_REQUEST.failure();
    return values.getFirst();
  }

  record Scope(String room,String lineage,String revision,boolean group) {}
  Scope scope(Authentication auth,Map<String,String> path,HttpServletRequest request) {
    if(request.getQueryString()!=null) throw INVALID_REQUEST.failure();
    boolean group="groups".equals(path.get("lane"));
    if(request.getHeader(group?"X-Direct-Authority":"X-Membership-Period")!=null) throw INVALID_REQUEST.failure();
    String lineage=header(request,group?"X-Membership-Period":"X-Direct-Authority");
    String revision=header(request,"X-Visibility-Revision");
    String room=path.get("room");
    runtime.requireType(auth,PremiumLab.target(room,lineage,revision),group?"GROUP":"DIRECT");
    return new Scope(room,lineage,revision,group);
  }

  @GetMapping("/messages/{id}/reactions")
  ResponseEntity<?> aggregate(Authentication a,@PathVariable Map<String,String> path,HttpServletRequest req) {
    var s=scope(a,path,req);
    return runtime.reaction(a,s.room(),s.lineage(),s.revision(),path.get("id"));
  }

  @PutMapping(value="/messages/{id}/reactions",consumes="application/json")
  ResponseEntity<?> mutate(Authentication a,@PathVariable Map<String,String> path,HttpServletRequest req) {
    var s=scope(a,path,req);
    return runtime.change(a,s.room(),s.lineage(),s.revision(),path.get("id"),req);
  }

  @PutMapping("/{resource:voice-uploads|uploads}/{op}")
  ResponseEntity<?> upload(Authentication a,@PathVariable Map<String,String> path,HttpServletRequest req) throws IOException {
    var s=scope(a,path,req);
    String sha=header(req,"X-Content-SHA256");
    if ("voice-uploads".equals(path.get("resource"))) return runtime.stage(a,s.room(),s.lineage(),s.revision(),path.get("op"),req,sha);
    if (!s.group()) throw NOT_FOUND.failure();
    return runtime.upload(a,s.room(),s.lineage(),s.revision(),path.get("op"),req,sha);
  }

  @DeleteMapping("/{resource:voice-uploads|uploads}/{op}")
  ResponseEntity<?> cancel(Authentication a,@PathVariable Map<String,String> path,HttpServletRequest req) {
    var s=scope(a,path,req);
    if ("voice-uploads".equals(path.get("resource"))) return runtime.cancel(a,s.room(),s.lineage(),s.revision(),path.get("op"));
    if (!s.group()) throw NOT_FOUND.failure();
    return runtime.cancelUpload(a,s.room(),s.lineage(),s.revision(),path.get("op"));
  }

  @GetMapping("/messages/{id}/audio")
  ResponseEntity<?> audio(Authentication a,@PathVariable Map<String,String> path,HttpServletRequest req) {
    var s=scope(a,path,req);
    return runtime.play(a,s.room(),s.lineage(),s.revision(),path.get("id"));
  }

  @GetMapping("/messages/{id}/typed")
  ResponseEntity<?> detail(Authentication a,@PathVariable Map<String,String> path,HttpServletRequest req) {
    var s=scope(a,path,req);
    var row=(Map<?,?>)runtime.detail(a,s.room(),s.lineage(),s.revision(),path.get("id")).getBody();
    var result=new LinkedHashMap<String,Object>();
    for(String key:List.of("kind","latitude","longitude","sha256")) result.put(key,row.get(key));
    result.put("messageId",row.get("id"));
    result.put("serverSequence",row.get("seq"));
    result.put("createdAt",row.get("created_at"));
    result.put("accuracyMeters",row.get("accuracy"));
    if(runtime.serving && "VOICE".equals(row.get("kind"))) {
      var meta=runtime.voiceMetadata(a,s.room(),s.lineage(),s.revision(),path.get("id"),(String)row.get("sha256"));
      result.put("mime",meta.mime());
      result.put("codec",meta.codec());
      result.put("rate",meta.rate());
      result.put("samples",meta.samples());
      result.put("millis",meta.millis());
      result.put("bytes",meta.bytes());
    }
    return PremiumLab.ok(result);
  }

  @GetMapping("/messages/{id}/attachments")
  ResponseEntity<?> files(Authentication a,@PathVariable Map<String,String> path,HttpServletRequest req) {
    var s=scope(a,path,req);
    if (!s.group()) throw NOT_FOUND.failure();
    var files=(List<?>)runtime.files(a,s.room(),s.lineage(),s.revision(),path.get("id")).getBody();
    return PremiumLab.ok(files.stream().map(GroupMediaCandidate.FileInfo.class::cast)
        .map(GroupMediaCandidate.FileInfo::projection).toList());
  }

  @GetMapping("/messages/{id}/attachments/{file}")
  ResponseEntity<StreamingResponseBody> stream(Authentication a,@PathVariable Map<String,String> path,HttpServletRequest req) {
    var s=scope(a,path,req);
    if (!s.group()) throw NOT_FOUND.failure();
    return runtime.stream(a,s.room(),s.lineage(),s.revision(),path.get("id"),path.get("file"));
  }

  @ExceptionHandler(DirectRestErrors.Failure.class)
  ResponseEntity<?> error(DirectRestErrors.Failure e){return runtime.error(e);}
  @ExceptionHandler({Reactions.Conflict.class,ReplyCandidate.Changed.class})
  ResponseEntity<?> conflict(){return runtime.conflict();}
  @ExceptionHandler(TransferBudget.Exhausted.class)
  ResponseEntity<?> quota(){return runtime.exhausted();}
  @ExceptionHandler({IllegalArgumentException.class,IOException.class})
  ResponseEntity<?> bad(){return runtime.bad();}
  @ExceptionHandler({org.springframework.dao.DataAccessException.class,org.springframework.transaction.TransactionException.class})
  ResponseEntity<?> unavailable(RuntimeException e){return runtime.unavailable(e);}
}
