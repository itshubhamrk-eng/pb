package com.staffbook.identity;

import com.staffbook.tenancy.Role;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

@Configuration
class Security {
  @Bean
  SecurityFilterChain chain(HttpSecurity http, JdbcClient db) throws Exception {
    return http
        .csrf(c -> c.spa())
        .addFilterBefore(new StaleSessionFilter(db), AuthorizationFilter.class)
        .authorizeHttpRequests(a -> a
            .requestMatchers("/api/session", "/api/setup", "/api/login").permitAll()
            .requestMatchers("/api/me", "/api/me/**").hasRole("STAFF")
            .requestMatchers("/api/logout", "/api/password").authenticated()
            .requestMatchers("/api/attendance/**", "/api/checkins/**", "/api/leave/**", "/api/approvals")
            .hasAnyRole("OWNER", "MANAGER")
            .requestMatchers("/api/**").hasRole("OWNER")
            .anyRequest().permitAll())
        .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
        .logout(l -> l.logoutUrl("/api/logout").logoutSuccessHandler((q, s, a) -> s.setStatus(204)))
        .build();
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
          .query((r, i) -> User.withUsername(r.getString(1)).password(r.getString(2)).roles(roles(membership.role())).build())
          .optional().orElseThrow(() -> new UsernameNotFoundException(name));
    };
  }

  /** A manager is still a staff member. */
  private static String[] roles(Role role) {
    return role == Role.MANAGER ? new String[] {"STAFF", "MANAGER"} : new String[] {role.name()};
  }
}
