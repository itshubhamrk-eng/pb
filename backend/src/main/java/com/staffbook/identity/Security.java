package com.staffbook.identity;

import com.staffbook.tenancy.CallerFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.session.DisableEncodeUrlFilter;

@Configuration
class Security {
  /**
   * The phone app: its login endpoints, and everything it asks with an access token. No session, and so no CSRF token,
   * because nothing here trusts a cookie the browser sends by itself. The web login does not exist here.
   */
  @Bean
  @Order(1)
  SecurityFilterChain bearerChain(HttpSecurity http, CallerFilter callers) throws Exception {
    var auth = PathPatternRequestMatcher.withDefaults().matcher("/api/auth/**");
    return http
        .securityMatcher(req -> auth.matches(req) || CallerFilter.bearer(req) != null)
        .csrf(c -> c.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .logout(l -> l.disable())
        .addFilterBefore((q, s, c) -> c.doFilter(new WithoutSession((HttpServletRequest) q), s), DisableEncodeUrlFilter.class)
        // Whoever has no caller after this is anonymous, which makes every refusal a 401.
        .addFilterBefore(callers, AnonymousAuthenticationFilter.class)
        .authorizeHttpRequests(a -> {
          a.requestMatchers("/api/auth/otp/**", "/api/auth/token", "/api/auth/logout").permitAll()
              .requestMatchers("/api/auth/**").authenticated()
              .requestMatchers("/api/session", "/api/setup", "/api/login", "/api/logout").denyAll();
          businessRules(a);
        })
        .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
        .build();
  }

  /** The web app: a session cookie and a CSRF token. */
  @Bean
  @Order(2)
  SecurityFilterChain sessionChain(HttpSecurity http, CallerFilter callers) throws Exception {
    return http
        .csrf(c -> c.spa())
        .addFilterBefore(callers, AuthorizationFilter.class)
        .authorizeHttpRequests(a -> {
          a.requestMatchers("/api/session", "/api/setup", "/api/login").permitAll()
              .requestMatchers("/api/logout").authenticated();
          businessRules(a);
        })
        .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
        .logout(l -> l.logoutUrl("/api/logout").logoutSuccessHandler((q, s, a) -> s.setStatus(204)))
        .build();
  }

  /** Who may use what, the same however they logged in. */
  private static void businessRules(
      AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry a) {
    a.requestMatchers("/api/me", "/api/me/**").hasRole("STAFF")
        .requestMatchers("/api/password").authenticated()
        .requestMatchers("/api/attendance/**", "/api/checkins/**", "/api/leave/**", "/api/approvals")
        .hasAnyRole("OWNER", "MANAGER")
        .requestMatchers("/api/**").hasRole("OWNER")
        .anyRequest().permitAll();
  }

  @Bean
  CallerFilter callers(JdbcClient db, Members members, WebSetup web, TokenService tokens) {
    return new CallerFilter(db, members, web, tokens);
  }

  /** The filter belongs to the two chains only; Spring Boot would also run it by itself for every request. */
  @Bean
  FilterRegistrationBean<CallerFilter> callersOnlyInTheChains(CallerFilter callers) {
    var registration = new FilterRegistrationBean<>(callers);
    registration.setEnabled(false);
    return registration;
  }

  @Bean
  PasswordEncoder encoder() {
    return new BCryptPasswordEncoder();
  }

  @Bean
  UserDetailsService users(JdbcClient db, WebSetup web) {
    return name -> {
      var membership = web.membership(name).orElseThrow(() -> new UsernameNotFoundException(name));
      return db.sql("SELECT username, password_hash FROM users WHERE id = ? AND password_hash IS NOT NULL")
          .param(membership.userId())
          .query((r, i) -> User.withUsername(r.getString(1)).password(r.getString(2)).roles(membership.role().grants()).build())
          .optional().orElseThrow(() -> new UsernameNotFoundException(name));
    };
  }
}
