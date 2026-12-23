package com.nexa.chat.backend.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;

@Configuration
class AuthRestSecurity {
  @Bean
  @Order(1)
  SecurityFilterChain authRestChain(HttpSecurity http) throws Exception {
    var paths = PathPatternRequestMatcher.withDefaults();
    // These routes authenticate their own credentials. Profile uses AccessTokens and SessionAuthority.
    return http.securityMatcher(new OrRequestMatcher(
            paths.matcher(HttpMethod.POST, AuthRestController.LOGIN),
            paths.matcher(HttpMethod.GET, AuthRestController.PROFILE),
            paths.matcher(HttpMethod.POST, AuthRestController.REFRESH),
            paths.matcher(HttpMethod.POST, AuthRestController.LOGOUT)))
        .csrf(csrf -> csrf.disable())
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
        .build();
  }
}
