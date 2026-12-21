package com.staffbook.identity;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration
class Security {
  @Bean
  SecurityFilterChain chain(HttpSecurity http) throws Exception {
    return http
        .csrf(c -> c.spa())
        .authorizeHttpRequests(a -> a
            .requestMatchers("/api/session", "/api/setup", "/api/login").permitAll()
            .requestMatchers("/api/me", "/api/me/**").hasRole("STAFF")
            .requestMatchers("/api/logout").authenticated()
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
  UserDetailsService users(JdbcClient db) {
    return name -> db.sql("SELECT username, password_hash, role FROM users WHERE username = ?").param(name)
        .query((r, i) -> User.withUsername(r.getString(1)).password(r.getString(2)).roles(r.getString(3)).build())
        .optional().orElseThrow(() -> new UsernameNotFoundException(name));
  }
}
