package com.staffbook.identity;

import static com.staffbook.common.Errors.bad;

import com.staffbook.common.Audit;
import com.staffbook.tenancy.Caller;
import com.staffbook.tenancy.CallerFilter;
import com.staffbook.tenancy.Role;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
public class AuthController {
  public record Credentials(String username, String password) {
    public String name() {
      return username == null ? "" : username.trim().toLowerCase();
    }

    public void check() {
      if (!name().matches("[a-z0-9._-]{3,30}")) throw bad("Username: 3 to 30 letters, numbers, dot, dash");
      if (password == null || password.length() < 8 || password.length() > 72) throw bad("Password needs 8 to 72 characters");
    }
  }

  private final JdbcClient db;
  private final PasswordEncoder encoder;
  private final UserDetailsService users;
  private final StringRedisTemplate redis;
  private final Audit audit;
  private final WebSetup web;
  private final Members members;
  private final TransactionTemplate transaction;

  AuthController(JdbcClient db, PasswordEncoder encoder, UserDetailsService users, StringRedisTemplate redis,
      Audit audit, WebSetup web, Members members, TransactionTemplate transaction) {
    this.web = web;
    this.members = members;
    this.transaction = transaction;
    this.audit = audit;
    this.db = db;
    this.encoder = encoder;
    this.users = users;
    this.redis = redis;
  }

  private boolean needsSetup() {
    return web.webTenantId().isEmpty();
  }

  @GetMapping("/session")
  Map<String, Object> session(Authentication auth, CsrfToken csrf) {
    csrf.getToken(); // makes sure the browser gets the CSRF cookie
    var out = new LinkedHashMap<String, Object>();
    out.put("setup", needsSetup());
    // Not a Caller parameter: visitors who are not logged in ask this too.
    out.put("user", auth != null && auth.getPrincipal() instanceof Caller caller
        ? view(username(caller), caller.role()) : null);
    return out;
  }

  private String username(Caller caller) {
    return db.sql("SELECT username FROM users WHERE id = ?").param(caller.userId()).query(String.class).single();
  }

  private static Map<String, Object> view(String username, Role role) {
    return Map.of("username", username, "role", role == Role.OWNER ? "owner" : "staff", "manager", role == Role.MANAGER);
  }

  @PostMapping("/setup")
  synchronized Map<String, Object> setup(@RequestBody Credentials c, HttpServletRequest req, HttpServletResponse res) {
    if (!needsSetup()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Owner account already exists");
    if (!Set.of("127.0.0.1", "0:0:0:0:0:0:0:1", "::1").contains(req.getRemoteAddr()) || req.getHeader("X-Forwarded-For") != null)
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Create the owner account on the server computer itself");
    c.check();
    String hash = encoder.encode(c.password());
    // Committed before the lock is released, so a second setup call sees the business.
    transaction.executeWithoutResult(status -> {
      long tenant = web.create("My business");
      members.add(tenant, web.addUser(c.name(), hash, ThreadLocalRandom.current().nextLong()), Role.OWNER, null);
    });
    return start(c.name(), req, res);
  }

  @PostMapping("/login")
  Map<String, Object> login(@RequestBody Credentials c, HttpServletRequest req, HttpServletResponse res) {
    String key = "login:fail:" + c.name();
    String count = redis.opsForValue().get(key);
    if (count != null && Integer.parseInt(count) >= 5)
      throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many wrong tries. Wait 15 minutes.");
    String stored = db.sql("SELECT password_hash FROM users WHERE username = ?").param(c.name())
        .query(String.class).optional().orElse(null);
    if (stored == null || c.password() == null || c.password().length() > 72 || !encoder.matches(c.password(), stored)
        || web.membership(c.name()).isEmpty()) {
      redis.opsForValue().increment(key);
      redis.expire(key, Duration.ofMinutes(15));
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Wrong username or password");
    }
    redis.delete(key);
    return start(c.name(), req, res);
  }

  record NewPassword(String current, String next) {}

  /** Keeps this session and ends the user's other ones. */
  @PostMapping("/password")
  void changePassword(@RequestBody NewPassword p, Caller caller, HttpServletRequest req) {
    web.requireWebSession(caller, req);
    String key = "password:fail:" + caller.userId();
    String count = redis.opsForValue().get(key);
    if (count != null && Integer.parseInt(count) >= 5)
      throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many wrong tries. Wait 15 minutes.");
    String stored = db.sql("SELECT password_hash FROM users WHERE id = ?").param(caller.userId()).query(String.class).single();
    if (p.current() == null || p.current().length() > 72 || !encoder.matches(p.current(), stored)) {
      redis.opsForValue().increment(key);
      redis.expire(key, Duration.ofMinutes(15));
      throw bad("Current password is wrong");
    }
    if (p.next() == null || p.next().length() < 8 || p.next().length() > 72) throw bad("Password needs 8 to 72 characters");
    long stamp = ThreadLocalRandom.current().nextLong();
    db.sql("UPDATE users SET password_hash = ?, stamp = ? WHERE id = ?")
        .params(encoder.encode(p.next()), stamp, caller.userId()).update();
    req.getSession().setAttribute(CallerFilter.STAMP, stamp);
    redis.delete(key);
    audit.log("password.changed", username(caller), "");
  }

  private Map<String, Object> start(String username, HttpServletRequest req, HttpServletResponse res) {
    var user = users.loadUserByUsername(username);
    var auth = UsernamePasswordAuthenticationToken.authenticated(username, null, user.getAuthorities());
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(auth);
    var session = req.getSession(true);
    req.changeSessionId();
    session.setAttribute(CallerFilter.STAMP,
        db.sql("SELECT stamp FROM users WHERE username = ?").param(username).query(Long.class).single());
    new HttpSessionSecurityContextRepository().saveContext(context, req, res);
    return view(username, web.membership(username).orElseThrow().role());
  }
}
