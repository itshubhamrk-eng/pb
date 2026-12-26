package com.staffbook.employee;

import static com.staffbook.common.Errors.bad;
import static com.staffbook.common.Errors.conflict;
import static com.staffbook.common.Errors.missing;

import com.staffbook.common.Audit;
import com.staffbook.common.Store;
import com.staffbook.identity.AuthController;
import com.staffbook.identity.Members;
import com.staffbook.identity.WebSetup;
import com.staffbook.payroll.PayrollService;
import com.staffbook.tenancy.Caller;
import com.staffbook.tenancy.Role;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/staff")
class EmployeeController {
  private static final String PHONE = "[0-9+ -]{0,20}";

  record Details(@NotBlank @Size(max = 40) String name, @NotBlank @Size(max = 30) String job,
      @Pattern(regexp = PHONE) String phone, @Size(max = 200) String address, LocalDate joiningDate,
      @Size(max = 40) String emergencyName, @Pattern(regexp = PHONE) String emergencyPhone, Long shiftId, Long branchId) {}

  record Manager(boolean manager) {}

  record PayrollDetails(boolean pf, boolean esi, @Pattern(regexp = "\\d{0,12}") String uan,
      @Pattern(regexp = "\\d{0,17}") String esiNumber, @Pattern(regexp = "\\d{0,18}") String bankAccount,
      @Pattern(regexp = "([A-Z]{4}0[A-Z0-9]{6})?") String ifsc,
      @Pattern(regexp = "([\\w.-]{2,}@[\\w.-]{2,})?") @Size(max = 60) String upi) {}

  record Pay(@Pattern(regexp = "monthly|daily|hourly") @NotNull String type, @Min(1) @Max(10_000_000) int rate) {}

  record NewStaff(@Valid @NotNull Details details, @Valid @NotNull Pay pay) {}

  record Advance(@Min(1) @Max(10_000_000) int amount, @Min(1) @Max(10_000_000) int installment) {}

  record Exit(LocalDate exitDate) {}

  record Revision(@NotNull YearMonth month, @Pattern(regexp = "monthly|daily|hourly") @NotNull String type,
      @Min(1) @Max(10_000_000) int rate, @NotBlank @Size(max = 200) String reason) {}

  private final Store store;
  private final PayrollService payroll;
  private final PasswordEncoder encoder;
  private final Audit audit;
  private final Clock clock;
  private final WebSetup web;
  private final Members members;

  EmployeeController(Store store, PayrollService payroll, PasswordEncoder encoder, Audit audit, Clock clock, WebSetup web,
      Members members) {
    this.web = web;
    this.members = members;
    this.store = store;
    this.payroll = payroll;
    this.encoder = encoder;
    this.audit = audit;
    this.clock = clock;
  }

  private static String text(String value) {
    return value == null ? "" : value.trim();
  }

  /** The membership of this staff member's login, if they have one. */
  private Optional<Members.Membership> login(long staffId) {
    return members.ofStaff(store.db.tenant(), staffId);
  }

  /** A manager's branch is the one on their staff record. */
  private void manages(Members.Membership m, Long branchId) {
    members.setBranches(m.id(), m.tenantId(), branchId == null ? Set.of() : Set.of(branchId));
  }

  private void save(long id, Details d) {
    if (d.shiftId() != null && store.shifts().stream().noneMatch(s -> s.id() == d.shiftId())) throw missing("Unknown shift");
    if (d.branchId() != null && store.branches().stream().noneMatch(b -> b.id() == d.branchId())) throw missing("Unknown branch");
    store.db.sql("""
        UPDATE staff SET name = :name, job = :job, phone = :phone, address = :address, joining_date = :joined,
          emergency_name = :emergencyName, emergency_phone = :emergencyPhone, shift_id = :shift, branch_id = :branch
        WHERE tenant_id = :tenant AND id = :id""")
        .param("name", d.name().trim()).param("job", d.job().trim()).param("phone", text(d.phone()))
        .param("address", text(d.address())).param("joined", d.joiningDate())
        .param("emergencyName", text(d.emergencyName())).param("emergencyPhone", text(d.emergencyPhone()))
        .param("shift", d.shiftId()).param("branch", d.branchId()).param("id", id).update();
    login(id).filter(m -> m.role() == Role.MANAGER).ifPresent(m -> manages(m, d.branchId()));
    store.changed();
  }

  @PostMapping
  @Transactional
  Store.Staff add(@Valid @RequestBody NewStaff s) {
    var key = new GeneratedKeyHolder();
    store.db.sql("INSERT INTO staff (tenant_id, name, job, pay_type, rate) VALUES (:tenant, :name, :job, :type, :rate)")
        .param("name", s.details().name().trim()).param("job", s.details().job().trim())
        .param("type", s.pay().type()).param("rate", s.pay().rate()).update(key);
    long id = key.getKey().longValue();
    save(id, s.details());
    audit.log("staff.added", s.details().name(), s.pay().type() + " " + s.pay().rate());
    return store.staff(id);
  }

  /** Pay is not changed here: salary revisions come with their own start date. */
  @PutMapping("/{id}")
  @Transactional
  Store.Staff edit(@PathVariable long id, @Valid @RequestBody Details d) {
    var before = store.staff(id);
    save(id, d);
    audit.log("staff.edited", before.name(), "before: " + before);
    return store.staff(id);
  }

  @GetMapping("/{id}")
  Map<String, Object> profile(@PathVariable long id) {
    var staff = store.staff(id);
    var out = new LinkedHashMap<String, Object>();
    out.put("staff", staff);
    out.put("net", payroll.forStaff(id, YearMonth.now(clock)).slip());
    out.put("starting", store.db.sql("SELECT pay_type AS type, rate FROM staff WHERE tenant_id = :tenant AND id = :id")
        .param("id", id).query().singleRow());
    out.put("revisions", store.db.sql("""
        SELECT id, effective_month AS month, pay_type AS type, rate, reason FROM salary_revision
        WHERE tenant_id = :tenant AND staff_id = :id ORDER BY effective_month DESC""").param("id", id).query().listOfRows());
    out.put("consentAt", store.db.sql("SELECT DATE_FORMAT(consent_at, '%Y-%m-%d') FROM staff WHERE tenant_id = :tenant AND id = :id")
        .param("id", id).query(String.class).optional().orElse(null));
    var login = login(id);
    out.put("manager", login.filter(m -> m.role() == Role.MANAGER).isPresent());
    out.put("username", login.flatMap(m -> web.username(m.tenantId(), m.userId())).orElse(null));
    return out;
  }

  /** A finalised month is never re-priced, so a change must start after the last one. */
  private void notPaidFrom(long id, String month) {
    store.lock(id);
    var last = store.db.sql("SELECT MAX(pay_month) FROM payslips WHERE tenant_id = :tenant AND staff_id = :id")
        .param("id", id).query(String.class).optional();
    if (last.isPresent() && month.compareTo(last.get()) <= 0)
      throw conflict("Salary is already finalised up to " + last.get() + ". Start the change after that month.");
  }

  /** The new salary applies from the 1st of the chosen month. Saving the same month again replaces it. */
  @PostMapping("/{id}/salary")
  @Transactional
  void revise(@PathVariable long id, @Valid @RequestBody Revision r) {
    var staff = store.staff(id);
    String month = r.month().toString();
    notPaidFrom(id, month);
    String reason = r.reason().trim();
    store.db.sql("""
        INSERT INTO salary_revision (tenant_id, staff_id, effective_month, pay_type, rate, reason)
        VALUES (:tenant, :staff, :month, :type, :rate, :reason)
        ON DUPLICATE KEY UPDATE pay_type = :type, rate = :rate, reason = :reason""")
        .param("staff", id).param("month", month).param("type", r.type()).param("rate", r.rate()).param("reason", reason)
        .update();
    store.changed();
    audit.log("salary.changed", staff.name(), "from " + month + ": " + r.type() + " " + r.rate() + ", " + reason);
  }

  @DeleteMapping("/{id}/salary/{revision}")
  @Transactional
  void removeRevision(@PathVariable long id, @PathVariable long revision) {
    var row = store.db.sql("""
        SELECT effective_month, pay_type, rate FROM salary_revision
        WHERE tenant_id = :tenant AND id = :id AND staff_id = :staff""").param("id", revision).param("staff", id)
        .query().listOfRows().stream().findFirst().orElseThrow(() -> missing("That change no longer exists"));
    notPaidFrom(id, (String) row.get("effective_month"));
    store.db.sql("DELETE FROM salary_revision WHERE tenant_id = :tenant AND id = :id").param("id", revision).update();
    store.changed();
    audit.log("salary.change-removed", store.staff(id).name(), row);
  }

  /** People who leave are kept, with their history. Their login is removed. */
  @PostMapping("/{id}/deactivate")
  @Transactional
  void deactivate(@PathVariable long id, @RequestBody Exit exit) {
    var staff = store.staff(id);
    LocalDate day = exit.exitDate() == null ? LocalDate.now(clock) : exit.exitDate();
    if (day.isAfter(LocalDate.now(clock))) throw bad("Exit date is in the future");
    if (staff.joiningDate() != null && day.isBefore(staff.joiningDate())) throw bad("Exit date is before joining date");
    store.db.sql("UPDATE staff SET active = FALSE, exit_date = :day WHERE tenant_id = :tenant AND id = :id")
        .param("day", day).param("id", id).update();
    login(id).ifPresent(m -> members.remove(m.tenantId(), m.userId()));
    store.changed();
    audit.log("staff.deactivated", staff.name(), "exit date " + day);
  }

  @PostMapping("/{id}/activate")
  @Transactional
  void activate(@PathVariable long id) {
    var staff = store.staff(id);
    store.db.sql("UPDATE staff SET active = TRUE, exit_date = NULL WHERE tenant_id = :tenant AND id = :id")
        .param("id", id).update();
    store.changed();
    audit.log("staff.activated", staff.name(), "was out since " + staff.exitDate());
  }

  @PostMapping("/{id}/advances")
  @Transactional
  void advance(@PathVariable long id, @Valid @RequestBody Advance a) {
    var staff = store.staff(id);
    if (!staff.active()) throw bad("This person has left");
    store.db.sql("""
        INSERT INTO advances (tenant_id, staff_id, amount, installment, given_on)
        VALUES (:tenant, :staff, :amount, :installment, :today)""")
        .param("staff", id).param("amount", a.amount()).param("installment", a.installment())
        .param("today", LocalDate.now(clock)).update();
    store.db.sql("""
        UPDATE staff SET advance_balance = advance_balance + :amount, installment = :installment
        WHERE tenant_id = :tenant AND id = :id""")
        .param("amount", a.amount()).param("installment", a.installment()).param("id", id).update();
    store.changed();
    audit.log("advance.given", staff.name(), a.amount() + ", recover " + a.installment() + " a month");
  }

  /** PF and ESI switches apply to months that are still draft. The history records that details changed, not the numbers. */
  @PutMapping("/{id}/payroll-details")
  void payrollDetails(@PathVariable long id, @Valid @RequestBody PayrollDetails d) {
    var staff = store.staff(id);
    store.db.sql("""
        UPDATE staff SET pf = :pf, esi = :esi, uan = :uan, esi_number = :esiNumber, bank_account = :account, ifsc = :ifsc,
          upi = :upi WHERE tenant_id = :tenant AND id = :id""")
        .param("pf", d.pf()).param("esi", d.esi()).param("uan", text(d.uan())).param("esiNumber", text(d.esiNumber()))
        .param("account", text(d.bankAccount())).param("ifsc", text(d.ifsc())).param("upi", text(d.upi())).param("id", id)
        .update();
    store.changed();
    audit.log("payroll-details.changed", staff.name(), "PF " + (d.pf() ? "on" : "off") + ", ESI " + (d.esi() ? "on" : "off"));
  }

  /**
   * A manager approves check-ins and leave and edits attendance for the others in their branch, and sees no salaries.
   * On the web the change ends their open sessions, so it applies from their next login. The app needs no such thing: the
   * role is read on every request.
   */
  @PutMapping("/{id}/manager")
  @Transactional
  void manager(@PathVariable long id, @RequestBody Manager m, Caller caller, HttpServletRequest req) {
    var staff = store.staff(id);
    var login = login(id).orElseThrow(() -> bad("Give this person a login first"));
    members.setRole(login.id(), m.manager() ? Role.MANAGER : Role.STAFF);
    manages(login, m.manager() ? staff.branchId() : null);
    if (web.managesLogins(caller, req)) web.endSessions(login.userId());
    audit.log(m.manager() ? "manager.set" : "manager.removed", staff.name(), "");
  }

  /** Creates the staff login, or replaces the one this person already has. */
  @PutMapping("/{id}/login")
  @Transactional
  void login(@PathVariable long id, @RequestBody AuthController.Credentials c, Caller caller, HttpServletRequest req) {
    web.requireWebSession(caller, req);
    var staff = store.staff(id);
    if (!staff.active()) throw bad("This person has left");
    c.check();
    var login = login(id);
    if (web.taken(c.name(), login.map(Members.Membership::userId).orElse(0L))) throw bad("Username is taken");
    String hash = encoder.encode(c.password());
    long stamp = ThreadLocalRandom.current().nextLong(); // ends the sessions of the login being replaced
    if (login.isPresent()) {
      // The same person, so their membership and role stay.
      web.replaceUser(login.get().userId(), c.name(), hash, stamp);
    } else {
      members.add(store.db.tenant(), web.addUser(c.name(), hash, stamp), Role.STAFF, id);
    }
    audit.log("login.set", staff.name(), "username " + c.name());
  }
}
