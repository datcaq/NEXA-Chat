package com.nexa.chat.backend;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

@Component
@Profile("serving-candidate")
@Order(-90)
final class ServingPrincipalLimit extends OncePerRequestFilter {
  private final ServingGuard guard;
  ServingPrincipalLimit(ServingGuard guard){ this.guard=guard; }

  @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
      throws IOException,ServletException {
    var auth=SecurityContextHolder.getContext().getAuthentication();
    if(auth instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated()){
      try {
        var op=ServingGuard.classify(req.getServletPath(),req.getMethod());
        if(!guard.allow(op,"actor:"+jwt.getToken().getSubject())){
          res.setStatus(429);
          res.setHeader("Cache-Control","no-store");
          res.setHeader("Retry-After",guard.retrySeconds());
          res.setContentType("application/json");
          res.getWriter().write("{\"code\":\"RATE_LIMITED\"}");
          return;
        }
      } catch(Exception failure){
        res.setStatus(503);res.setHeader("Cache-Control","no-store");return;
      }
    }
    chain.doFilter(req,res);
  }
}
