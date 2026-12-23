package com.nexa.chat.backend.privacy;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.*;

@Component
@org.springframework.context.annotation.Profile("serving-candidate & !production & !prod")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
    name={"nexa.premium.serving.enabled","nexa.package2.isolated","nexa.package2.avatars.enabled"},havingValue="true")
public final class PeerAvatar extends org.springframework.web.filter.OncePerRequestFilter {
  private static final String HEADER="X-Nexa-Peer-Avatar";
  protected void doFilterInternal(HttpServletRequest req,HttpServletResponse response,FilterChain chain)
      throws IOException,ServletException {
    if ("1".equals(req.getHeader(HEADER))) {
      req.setAttribute(PeerAvatar.class.getName(),Boolean.TRUE);
      response.addHeader("Vary",HEADER);
    }
    chain.doFilter(req,response);
  }

  public static boolean optedIn() {
    return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs
        && Boolean.TRUE.equals(attrs.getRequest().getAttribute(PeerAvatar.class.getName()));
  }

  // An opaque locator only. Recompute under current pair, session and account fences on every read.
  static String token(UUID image,UUID viewer,UUID grant,long revision) {
    var data=ByteBuffer.allocate(56);
    for(UUID id:List.of(image,viewer,grant)) data.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
    data.putLong(revision);
    try {
      var digest=MessageDigest.getInstance("SHA-256").digest(data.array());
      return Base64.getUrlEncoder().withoutPadding().encodeToString(
          ByteBuffer.allocate(48).put(data.array(),0,16).put(digest).array());
    } catch(java.security.NoSuchAlgorithmException impossible) {throw new IllegalStateException(impossible);}
  }

  static UUID locator(String ref) {
    if (!ref.matches("[A-Za-z0-9_-]{64}")) throw ContactsFailure.NOT_FOUND.error();
    var data=ByteBuffer.wrap(Base64.getUrlDecoder().decode(ref));
    return new UUID(data.getLong(),data.getLong());
  }

  // Only called in already admitted projections. Metadata policy alone does not establish friendship.
  public static String reference(JdbcTemplate db,UUID viewer,UUID grant) {
    return db.query("""
        select a.avatar_id,a.revision from nexa_relationship_candidate.direct_authority_grants g
        join nexa_relationship_candidate.relationship_pairs p on p.id=g.pair_id
        join nexa_relationship_candidate.friendships f on f.pair_id=p.id and f.active
        join nexa_auth_candidate.private_avatars a on a.user_id=case when g.actor_is_low then p.account_high else p.account_low end
        where g.id=? and g.lifecycle='ACTIVE' and (case when g.actor_is_low then p.account_low else p.account_high end)=?
        """,(rs,i)->token(rs.getObject(1,UUID.class),viewer,grant,rs.getLong(2)),grant,viewer)
        .stream().findFirst().orElse(null);
  }
}
