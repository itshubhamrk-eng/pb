package com.staffbook.tenancy;

import java.security.Principal;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

/** Who is asking, in which business. Built fresh on every request by CallerFilter. */
public record Caller(long userId, Long tenantId, Role role, Long staffId, Set<Long> branchIds, String name)
    implements Principal {
  /** The user id, so that whatever logs Authentication.getName() never logs a person's name. */
  @Override
  public String getName() {
    return String.valueOf(userId);
  }

  public long tenant() {
    if (tenantId == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No business selected");
    return tenantId;
  }

  public boolean owner() {
    return role == Role.OWNER;
  }

  public boolean manager() {
    return role == Role.MANAGER;
  }

  public static Caller current() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null && auth.getPrincipal() instanceof Caller caller) return caller;
    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Log in again");
  }
}
