package com.staffbook;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class AuthController {
  record Credentials(String username, String password) {
    String name() {
      return username == null ? "" : username.trim().toLowerCase();
    }

    void check() {
      if (!name().matches("[a-z0-9._-]{3,30}")) throw bad("Username: 3 to 30 letters, numbers, dot, dash");
      if (password == null || password.length() < 8 || password.length() > 72) throw bad("Password needs 8 to 72 characters");
    }
  }

  private final JdbcClient db;
  private final PasswordEncoder encoder;
  private final UserDetailsService users;
  private final StringRedisTemplate redis;

  AuthController(JdbcClient db, PasswordEncoder encoder, UserDetailsService users, StringRedisTemplate redis) {
    this.db = db;
    this.encoder = encoder;
    this.users = users;
    this.redis = redis;
  }

  static ResponseStatusException bad(String message) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }

  private boolean needsSetup() {
    return db.sql("SELECT COUNT(*) FROM users WHERE role = 'OWNER'").query(Integer.class).single() == 0;
  }

  @GetMapping("/session")
  Map<String, Object> session(Authentication auth, CsrfToken csrf) {
    csrf.getToken(); // makes sure the browser gets the CSRF cookie
    var out = new LinkedHashMap<String, Object>();
    out.put("setup", needsSetup());
    out.put("user", auth == null || auth instanceof AnonymousAuthenticationToken ? null : view(auth));
    return out;
  }

  private Map<String, String> view(Authentication auth) {
    String role = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_OWNER")) ? "owner" : "staff";
    return Map.of("username", auth.getName(), "role", role);
  }

  @PostMapping("/setup")
  synchronized Map<String, String> setup(@RequestBody Credentials c, HttpServletRequest req, HttpServletResponse res) {
    if (!needsSetup()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Owner account already exists");
    if (!Set.of("127.0.0.1", "0:0:0:0:0:0:0:1", "::1").contains(req.getRemoteAddr()) || req.getHeader("X-Forwarded-For") != null)
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Create the owner account on the server computer itself");
    c.check();
    db.sql("INSERT INTO users (username, password_hash, role) VALUES (?, ?, 'OWNER')")
        .params(c.name(), encoder.encode(c.password())).update();
    return start(c.name(), req, res);
  }

  @PostMapping("/login")
  Map<String, String> login(@RequestBody Credentials c, HttpServletRequest req, HttpServletResponse res) {
    String key = "login:fail:" + c.name();
    String count = redis.opsForValue().get(key);
    if (count != null && Integer.parseInt(count) >= 5)
      throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many wrong tries. Wait 15 minutes.");
    String stored = db.sql("SELECT password_hash FROM users WHERE username = ?").param(c.name())
        .query(String.class).optional().orElse(null);
    if (stored == null || c.password() == null || c.password().length() > 72 || !encoder.matches(c.password(), stored)) {
      redis.opsForValue().increment(key);
      redis.expire(key, Duration.ofMinutes(15));
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Wrong username or password");
    }
    redis.delete(key);
    return start(c.name(), req, res);
  }

  private Map<String, String> start(String username, HttpServletRequest req, HttpServletResponse res) {
    var user = users.loadUserByUsername(username);
    var auth = UsernamePasswordAuthenticationToken.authenticated(username, null, user.getAuthorities());
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(auth);
    req.getSession(true);
    req.changeSessionId();
    new HttpSessionSecurityContextRepository().saveContext(context, req, res);
    return view(auth);
  }
}
