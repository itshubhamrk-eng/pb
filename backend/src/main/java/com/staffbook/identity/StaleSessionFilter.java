package com.staffbook.identity;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Ends sessions whose login was removed, taken out of the web business, replaced or given a new password. */
class StaleSessionFilter extends OncePerRequestFilter {
  static final String STAMP = "stamp";

  private final JdbcClient db;

  StaleSessionFilter(JdbcClient db) {
    this.db = db;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
      throws ServletException, IOException {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null && !(auth instanceof AnonymousAuthenticationToken)) {
      var session = req.getSession(false);
      Object mine = session == null ? null : session.getAttribute(STAMP);
      var current = db.sql("""
          SELECT u.stamp FROM users u JOIN memberships m ON m.user_id = u.id JOIN tenants t ON t.id = m.tenant_id
          WHERE t.web_login AND u.username = ?""").param(auth.getName()).query(Long.class).optional();
      if (current.isEmpty() || !current.get().equals(mine)) {
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext(); // the request carries on as a visitor who is not logged in
      }
    }
    chain.doFilter(req, res);
  }
}
