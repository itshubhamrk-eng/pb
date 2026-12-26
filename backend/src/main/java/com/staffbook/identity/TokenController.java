package com.staffbook.identity;

import com.staffbook.tenancy.Caller;
import com.staffbook.tenancy.Role;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Logging a phone in and out, and choosing the business it works in. */
@RestController
@RequestMapping("/api/auth")
class TokenController {
  record Verify(String mobile, String code, String deviceName) {}

  record Refresh(String refreshToken, Long tenantId) {}

  record Logout(String refreshToken) {}

  record Person(long id, String name, String mobile) {}

  record Business(long tenantId, String name, Role role) {}

  record Context(Long tenantId, String name, Role role) {}

  record LoggedIn(String refreshToken, Person user, boolean superAdmin, List<Business> businesses) {}

  record Token(String accessToken, int expiresIn, String refreshToken, Context context) {}

  record Me(Person user, boolean superAdmin, List<Business> businesses, Context context) {}

  private record Account(Person person, boolean superAdmin) {}

  private final OtpService otp;
  private final TokenService tokens;
  private final Members members;
  private final JdbcClient db;

  TokenController(OtpService otp, TokenService tokens, Members members, JdbcClient db) {
    this.otp = otp;
    this.tokens = tokens;
    this.members = members;
    this.db = db;
  }

  /** The same refusal whatever the reason, so it does not tell who is registered. */
  @PostMapping("/otp/verify")
  LoggedIn verify(@RequestBody Verify body, HttpServletRequest req) {
    long user = otp.verify(body.mobile(), body.code(), req.getRemoteAddr())
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Wrong or expired code"));
    var account = account(user);
    return new LoggedIn(tokens.newDevice(user, body.deviceName()), account.person(), account.superAdmin(), businesses(user));
  }

  @PostMapping("/token")
  Token token(@RequestBody Refresh body) {
    var issued = tokens.issue(body.refreshToken(), body.tenantId());
    return new Token(issued.accessToken(), issued.expiresIn(), issued.refreshToken(),
        new Context(issued.tenantId(), issued.tenantName(), issued.role()));
  }

  @PostMapping("/logout")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void logout(@RequestBody Logout body) {
    tokens.logout(body.refreshToken());
  }

  @GetMapping("/me")
  Me me(Caller caller) {
    var account = account(caller.userId());
    var businesses = businesses(caller.userId());
    String name = businesses.stream().filter(b -> caller.tenantId() != null && b.tenantId() == caller.tenantId())
        .map(Business::name).findFirst().orElse(null);
    return new Me(account.person(), account.superAdmin(), businesses, new Context(caller.tenantId(), name, caller.role()));
  }

  private Account account(long userId) {
    return db.sql("SELECT id, name, mobile, super_admin FROM users WHERE id = ?").param(userId)
        .query((r, i) -> new Account(new Person(r.getLong(1), r.getString(2), r.getString(3)), r.getBoolean(4))).single();
  }

  private List<Business> businesses(long userId) {
    return members.ofUser(userId).stream().map(m -> new Business(m.tenantId(), m.tenantName(), m.role())).toList();
  }
}
