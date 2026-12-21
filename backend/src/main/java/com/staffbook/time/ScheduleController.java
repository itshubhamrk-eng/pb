package com.staffbook.time;

import static com.staffbook.common.Errors.bad;

import com.staffbook.common.Audit;
import com.staffbook.common.Store;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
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
      store.db.sql("INSERT INTO shift (name, start_time, end_time, grace_minutes, weekly_off) VALUES (?, ?, ?, ?, ?)")
          .params(s.name().trim(), s.start(), s.end(), s.graceMinutes(), s.weeklyOff()).update();
    } catch (DuplicateKeyException e) {
      throw bad("A shift with that name exists");
    }
    audit.log("shift.added", s.name(), s);
  }

  @DeleteMapping("/shifts/{id}")
  void removeShift(@PathVariable long id) {
    store.db.sql("DELETE FROM shift WHERE id = ?").param(id).update();
    store.changed();
    audit.log("shift.removed", String.valueOf(id), "");
  }

  @GetMapping("/holidays")
  List<Map<String, Object>> holidays() {
    return store.db.sql("SELECT DATE_FORMAT(day, '%Y-%m-%d') AS day, name FROM holiday ORDER BY day DESC").query().listOfRows();
  }

  @PostMapping("/holidays")
  void addHoliday(@Valid @RequestBody Holiday h) {
    store.db.sql("INSERT INTO holiday (day, name) VALUES (?, ?) ON DUPLICATE KEY UPDATE name = ?")
        .params(h.day(), h.name().trim(), h.name().trim()).update();
    audit.log("holiday.added", h.day().toString(), h.name());
  }

  @DeleteMapping("/holidays/{day}")
  void removeHoliday(@PathVariable LocalDate day) {
    store.db.sql("DELETE FROM holiday WHERE day = ?").param(day).update();
    audit.log("holiday.removed", day.toString(), "");
  }
}
