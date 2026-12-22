package com.staffbook.common;

import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Whose records the logged-in person may handle: the owner everyone's, a manager the others in their own branch. */
@Component
public class Scope {
  private final Store store;

  Scope(Store store) {
    this.store = store;
  }

  /** The staff record behind a staff login, read each time so a removed login stops working at once. */
  public Store.Staff self(Authentication auth) {
    long id = store.db.sql("SELECT staff_id FROM users WHERE username = ? AND role = 'STAFF'").param(auth.getName())
        .query(Long.class).optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Log in again"));
    return store.staff(id);
  }

  /** Null for the owner. */
  private Store.Staff manager(Authentication auth) {
    if (auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_OWNER"))) return null;
    int manager = store.db.sql("SELECT COUNT(*) FROM users WHERE username = ? AND manager").param(auth.getName())
        .query(Integer.class).single();
    if (manager == 0) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not allowed");
    return self(auth);
  }

  private static boolean covers(Store.Staff manager, Store.Staff s) {
    // Managers do not handle their own attendance or leave.
    return manager == null || (manager.id() != s.id() && Objects.equals(manager.branchId(), s.branchId()));
  }

  public boolean covers(Authentication auth, Store.Staff s) {
    return covers(manager(auth), s);
  }

  public List<Store.Staff> visible(Authentication auth, List<Store.Staff> all) {
    var manager = manager(auth);
    return all.stream().filter(s -> covers(manager, s)).toList();
  }

  /** The staff member, or 403 when they are outside this person's branch. */
  public Store.Staff staff(Authentication auth, long id) {
    var s = store.staff(id);
    if (!covers(auth, s)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not in your branch");
    return s;
  }
}
