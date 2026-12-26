package com.staffbook.tenancy;

import com.staffbook.identity.Members;
import com.staffbook.identity.TokenService;
import com.staffbook.identity.WebSetup;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Turns an access token or a logged-in session into a Caller for this request only. A request with an access token is
 * judged by that alone: its session, if any, is not looked at. Ends sessions whose login was removed, taken out of the
 * web business, replaced or given a new password.
 */
public class CallerFilter extends OncePerRequestFilter {
  /** Session attribute holding the user's stamp at login. */
  public static final String STAMP = "stamp";

  /** Request attribute, TRUE when the caller comes from a web session. */
  public static final String WEB_SESSION = CallerFilter.class.getName() + ".webSession";
  private static final String BEARER = "Bearer ";

  private record Account(long id, long stamp, String name) {}

  private final JdbcClient db;
  private final Members members;
  private final WebSetup web;
  private final TokenService tokens;

  public CallerFilter(JdbcClient db, Members members, WebSetup web, TokenService tokens) {
    this.db = db;
    this.members = members;
    this.web = web;
    this.tokens = tokens;
  }

  /** The token of a bearer request; null when this is not one. Also decides which security chain the request goes to. */
  public static String bearer(HttpServletRequest req) {
    String header = req.getHeader(HttpHeaders.AUTHORIZATION);
    return header != null && header.regionMatches(true, 0, BEARER, 0, BEARER.length())
        ? header.substring(BEARER.length()).trim() : null;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
      throws ServletException, IOException {
    String token = bearer(req);
    if (token != null) {
      SecurityContextHolder.clearContext();
      tokens.read(token).flatMap(this::caller).ifPresent(CallerFilter::set);
      chain.doFilter(req, res);
      return;
    }
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null && !(auth instanceof AnonymousAuthenticationToken)) {
      var session = req.getSession(false);
      var caller = session == null ? null : caller(auth.getName(), session.getAttribute(STAMP));
      if (caller == null) {
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext(); // the request carries on as a visitor who is not logged in
      } else {
        req.setAttribute(WEB_SESSION, true);
        set(caller);
      }
    }
    chain.doFilter(req, res);
  }

  private static void set(Caller caller) {
    // A new context: the one already there is the object the session holds.
    var context = SecurityContextHolder.createEmptyContext();
    var authorities = Arrays.stream(caller.role().grants()).map("ROLE_"::concat).toList();
    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(caller, null,
        AuthorityUtils.createAuthorityList(authorities)));
    SecurityContextHolder.setContext(context);
  }

  /** Empty when the phone was logged out, or the person no longer has what the token was made for. */
  private Optional<Caller> caller(TokenService.Claims claims) {
    record Person(String name, boolean superAdmin) {}
    long user = claims.userId();
    var person = db.sql("SELECT u.name, u.super_admin FROM devices d JOIN users u ON u.id = d.user_id WHERE d.id = ? AND u.id = ?")
        .params(claims.deviceId(), user).query((r, i) -> new Person(r.getString(1), r.getBoolean(2))).optional();
    if (claims.tenantId() == null)
      return person.filter(Person::superAdmin).map(p -> new Caller(user, null, Role.SUPER_ADMIN, null, Set.of(), p.name()));
    return person.flatMap(p -> members.find(user, claims.tenantId())
        .map(m -> new Caller(user, m.tenantId(), m.role(), m.staffId(), m.branchIds(), p.name())));
  }

  /** Null when this session is no longer good. */
  private Caller caller(String username, Object stamp) {
    var account = db.sql("SELECT id, stamp, name FROM users WHERE username = ?").param(username)
        .query((r, i) -> new Account(r.getLong(1), r.getLong(2), r.getString(3))).optional().orElse(null);
    if (account == null || !Long.valueOf(account.stamp()).equals(stamp)) return null;
    var tenant = web.webTenantId();
    return tenant.flatMap(t -> members.find(account.id(), t))
        .map(m -> new Caller(account.id(), m.tenantId(), m.role(), m.staffId(), m.branchIds(), account.name()))
        .orElse(null);
  }
}
