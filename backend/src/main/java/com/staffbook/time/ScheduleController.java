package com.staffbook.time;

import static com.staffbook.common.Errors.bad;
import static com.staffbook.common.Errors.missing;

import com.staffbook.common.Audit;
import com.staffbook.common.Store;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Shifts and holidays. */
@RestController
@RequestMapping("/api")
class ScheduleController {
  private static final String TIME = "([01]\\d|2[0-3]):[0-5]\\d";

  record NewShift(@NotBlank @Size(max = 30) String name, @NotNull @Pattern(regexp = TIME) String start,
      @NotNull @Pattern(regexp = TIME) String end, @Min(0) @Max(240) int graceMinutes, @Min(1) @Max(7) Integer weeklyOff) {}

  record Holiday(@NotNull LocalDate day, @NotBlank @Size(max = 40) String name) {}

  private final Store store;
  private final Audit audit;

  ScheduleController(Store store, Audit audit) {
    this.store = store;
    this.audit = audit;
  }

  @GetMapping("/shifts")
  List<Store.Shift> shifts() {
    return store.shifts();
  }

  @PostMapping("/shifts")
  void addShift(@Valid @RequestBody NewShift s) {
    if (s.start().equals(s.end())) throw bad("Start and end time are the same");
    try {
      store.db.sql("""
          INSERT INTO shift (tenant_id, name, start_time, end_time, grace_minutes, weekly_off)
          VALUES (:tenant, :name, :start, :end, :grace, :weeklyOff)""")
          .param("name", s.name().trim()).param("start", s.start()).param("end", s.end())
          .param("grace", s.graceMinutes()).param("weeklyOff", s.weeklyOff()).update();
    } catch (DuplicateKeyException e) {
      throw bad("A shift with that name exists");
    }
    audit.log("shift.added", s.name(), s);
  }

  /** Its staff are left without a shift. */
  @DeleteMapping("/shifts/{id}")
  @Transactional
  void removeShift(@PathVariable long id) {
    store.db.sql("UPDATE staff SET shift_id = NULL WHERE tenant_id = :tenant AND shift_id = :id").param("id", id).update();
    if (store.db.sql("DELETE FROM shift WHERE tenant_id = :tenant AND id = :id").param("id", id).update() == 0)
      throw missing("Unknown shift");
    store.changed();
    audit.log("shift.removed", String.valueOf(id), "");
  }

  @GetMapping("/holidays")
  List<Map<String, Object>> holidays() {
    return store.db.sql("""
        SELECT DATE_FORMAT(day, '%Y-%m-%d') AS day, name FROM holiday WHERE tenant_id = :tenant ORDER BY day DESC""")
        .query().listOfRows();
  }

  @PostMapping("/holidays")
  void addHoliday(@Valid @RequestBody Holiday h) {
    store.db.sql("""
        INSERT INTO holiday (tenant_id, day, name) VALUES (:tenant, :day, :name) ON DUPLICATE KEY UPDATE name = :name""")
        .param("day", h.day()).param("name", h.name().trim()).update();
    audit.log("holiday.added", h.day().toString(), h.name());
  }

  @DeleteMapping("/holidays/{day}")
  void removeHoliday(@PathVariable LocalDate day) {
    if (store.db.sql("DELETE FROM holiday WHERE tenant_id = :tenant AND day = :day").param("day", day).update() == 0)
      throw missing("Unknown holiday");
    audit.log("holiday.removed", day.toString(), "");
  }
}
