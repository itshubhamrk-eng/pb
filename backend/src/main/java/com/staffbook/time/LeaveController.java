package com.staffbook.time;

import static com.staffbook.common.Errors.bad;
import static com.staffbook.common.Errors.conflict;
import static com.staffbook.common.Errors.missing;

import com.staffbook.common.Audit;
import com.staffbook.common.Notices;
import com.staffbook.common.Scope;
import com.staffbook.common.Store;
import com.staffbook.tenancy.Caller;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Staff ask for leave; the owner or their manager decides. Approved days become paid leave in attendance. */
@RestController
@RequestMapping("/api")
class LeaveController {
  record Request(@NotNull LocalDate from, @NotNull LocalDate to, @NotBlank @Size(max = 200) String reason) {}

  private record Asked(long staffId, LocalDate from, LocalDate to, String status) {}

  private final Store store;
  private final Scope scope;
  private final LeaveService leave;
  private final Notices notices;
  private final Audit audit;
  private final Clock clock;

  LeaveController(Store store, Scope scope, LeaveService leave, Notices notices, Audit audit, Clock clock) {
    this.store = store;
    this.scope = scope;
    this.leave = leave;
    this.notices = notices;
    this.audit = audit;
    this.clock = clock;
  }

  @PostMapping("/me/leave")
  @Transactional
  void ask(Caller caller, @Valid @RequestBody Request r) {
    var staff = scope.self(caller);
    if (r.from().isBefore(LocalDate.now(clock))) throw bad("Leave starts today or later");
    if (r.to().isBefore(r.from()) || r.from().plusDays(30).isBefore(r.to())) throw bad("Leave is 1 to 31 days");
    store.lock(staff.id());
    int overlap = store.db.sql("""
        SELECT COUNT(*) FROM leave_request WHERE tenant_id = :tenant AND staff_id = :staff AND status <> 'REJECTED'
          AND from_date <= :to AND to_date >= :from""")
        .param("staff", staff.id()).param("to", r.to()).param("from", r.from()).query(Integer.class).single();
    if (overlap > 0) throw conflict("You already asked for leave on these dates");
    store.db.sql("""
        INSERT INTO leave_request (tenant_id, staff_id, from_date, to_date, reason, created_at)
        VALUES (:tenant, :staff, :from, :to, :reason, :now)""")
        .param("staff", staff.id()).param("from", r.from()).param("to", r.to()).param("reason", r.reason().trim())
        .param("now", LocalDateTime.now(clock)).update();
    audit.log("leave.asked", staff.name(), r.from() + " to " + r.to() + ", " + r.reason().trim());
  }

  @DeleteMapping("/me/leave/{id}")
  void cancel(Caller caller, @PathVariable long id) {
    var staff = scope.self(caller);
    if (store.db.sql("SELECT COUNT(*) FROM leave_request WHERE tenant_id = :tenant AND id = :id AND staff_id = :staff")
        .param("id", id).param("staff", staff.id()).query(Integer.class).single() == 0)
      throw missing("That request no longer exists");
    int gone = store.db.sql("""
        DELETE FROM leave_request WHERE tenant_id = :tenant AND id = :id AND staff_id = :staff AND status = 'PENDING'""")
        .param("id", id).param("staff", staff.id()).update();
    if (gone == 0) throw conflict("Only a request that is still waiting can be cancelled");
    audit.log("leave.cancelled", staff.name(), "request " + id);
  }

  @PostMapping("/me/notices/seen")
  void seen(Caller caller) {
    notices.seen(scope.self(caller).id());
  }

  /** Check-ins and leave requests waiting for this person's decision. */
  @GetMapping("/approvals")
  Map<String, Object> approvals(Caller caller) {
    LocalDate today = LocalDate.now(clock);
    var checkins = new ArrayList<Map<String, Object>>();
    for (var s : scope.visible(caller, store.everyone())) {
      // A night shift can still be waiting from yesterday.
      for (LocalDate day : List.of(today, today.minusDays(1))) {
        Object note = store.mark(s.id(), day).get("pending");
        if (note == null) continue;
        checkins.add(Map.of("id", s.id(), "name", s.name(), "note", note, "date", day.toString(),
            "selfie", store.hasSelfie(s.id(), day)));
        break;
      }
    }
    var requests = new ArrayList<Map<String, Object>>();
    for (var row : store.db.sql("""
        SELECT id, staff_id AS staffId, DATE_FORMAT(from_date, '%Y-%m-%d') AS fromDate,
          DATE_FORMAT(to_date, '%Y-%m-%d') AS toDate, reason
        FROM leave_request WHERE tenant_id = :tenant AND status = 'PENDING' ORDER BY id""").query().listOfRows()) {
      var staff = store.staff(((Number) row.get("staffId")).longValue());
      if (!scope.covers(caller, staff)) continue;
      var item = new LinkedHashMap<String, Object>(row);
      item.put("name", staff.name());
      item.put("used", leave.used(staff.id()));
      item.put("allowance", store.settings().leaveDays());
      requests.add(item);
    }
    return Map.of("checkins", checkins, "leave", requests);
  }

  /** Approving marks each working day in the range as paid leave, unless that day already has a mark. */
  @PostMapping("/leave/{id}/{decision}")
  @Transactional
  void decide(Caller caller, @PathVariable long id, @PathVariable String decision) {
    var asked = store.db.sql("""
        SELECT staff_id, from_date, to_date, status FROM leave_request
        WHERE tenant_id = :tenant AND id = :id FOR UPDATE""").param("id", id)
        .query((r, i) -> new Asked(r.getLong(1), r.getObject(2, LocalDate.class), r.getObject(3, LocalDate.class), r.getString(4)))
        .optional().orElseThrow(() -> missing("That request no longer exists"));
    var staff = scope.staff(caller, asked.staffId());
    if (!asked.status().equals("PENDING")) throw conflict("Already decided");
    boolean approve = decision.equals("approve");
    if (!approve && !decision.equals("reject")) throw bad("Unknown decision");
    if (approve) {
      store.lock(staff.id());
      for (LocalDate day = asked.from(); !day.isAfter(asked.to()); day = day.plusDays(1)) {
        if (store.isFinal(staff.id(), day)) throw conflict("Salary for " + YearMonth.from(day) + " is finalised");
        if (store.dayOff(staff, day) != null || store.mark(staff.id(), day).get("status") != null) continue;
        store.db.sql("""
            INSERT INTO attendance (tenant_id, staff_id, work_date, status, note)
            VALUES (:tenant, :staff, :day, 'V', 'Leave approved')
            ON DUPLICATE KEY UPDATE status = 'V', note = 'Leave approved', pending_note = NULL""")
            .param("staff", staff.id()).param("day", day).update();
      }
    }
    store.db.sql("UPDATE leave_request SET status = :status, decided_by = :by WHERE tenant_id = :tenant AND id = :id")
        .param("status", approve ? "APPROVED" : "REJECTED").param("by", caller.name()).param("id", id).update();
    String dates = asked.from() + " to " + asked.to();
    notices.send(staff.id(), approve ? "LEAVE_APPROVED" : "LEAVE_REJECTED", dates);
    store.changed();
    audit.log("leave." + (approve ? "approved" : "rejected"), staff.name(), dates);
  }
}
