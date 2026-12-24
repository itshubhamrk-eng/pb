package com.staffbook.common;

import com.staffbook.tenancy.Caller;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Whose records the logged-in person may handle: the owner everyone's, a manager the others in their own branch. */
@Component
public class Scope {
  private final Store store;

  Scope(Store store) {
    this.store = store;
  }

  /** The staff record behind a staff login. */
  public Store.Staff self(Caller caller) {
    if (caller.staffId() == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Log in again");
    return store.staff(caller.staffId());
  }

  private static void requireHandler(Caller caller) {
    if (!caller.owner() && !caller.manager()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not allowed");
  }

  public boolean covers(Caller caller, Store.Staff s) {
    requireHandler(caller);
    if (caller.owner()) return true;
    // Managers do not handle their own attendance or leave. One without a branch handles the staff without a branch.
    if (Long.valueOf(s.id()).equals(caller.staffId())) return false;
    return s.branchId() == null ? caller.branchIds().isEmpty() : caller.branchIds().contains(s.branchId());
  }

  public List<Store.Staff> visible(Caller caller, List<Store.Staff> all) {
    requireHandler(caller);
    return all.stream().filter(s -> covers(caller, s)).toList();
  }

  /** The staff member, or 403 when they are outside this person's branch. */
  public Store.Staff staff(Caller caller, long id) {
    var s = store.staff(id);
    if (!covers(caller, s)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not in your branch");
    return s;
  }
}
