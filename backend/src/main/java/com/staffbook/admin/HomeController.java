package com.staffbook.admin;

import com.staffbook.common.Store;
import com.staffbook.payroll.PayrollService;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

@RestController
class HomeController {
  private final Store store;
  private final PayrollService payroll;
  private final ObjectMapper json;
  private final Clock clock;

  HomeController(Store store, PayrollService payroll, ObjectMapper json, Clock clock) {
    this.store = store;
    this.payroll = payroll;
    this.json = json;
    this.clock = clock;
  }

  /** Cached in Redis for a minute, and dropped whenever data changes. */
  @GetMapping(value = "/api/home", produces = "application/json")
  String home() {
    LocalDate today = LocalDate.now(clock);
    String cached = store.redis.opsForValue().get(store.db.key(Store.HOME_CACHE));
    if (cached != null && cached.startsWith("{\"date\":\"" + today)) return cached;
    var everyone = store.everyone();
    int present = 0, absent = 0, late = 0, leave = 0;
    for (var s : everyone) {
      String status = (String) store.mark(s.id(), today).get("status");
      if (status != null && "PLH".contains(status)) present++;
      if ("A".equals(status)) absent++;
      if ("L".equals(status)) late++;
      if ("V".equals(status)) leave++;
    }
    var out = new LinkedHashMap<String, Object>();
    out.put("date", today.toString());
    out.put("present", present);
    out.put("absent", absent);
    out.put("late", late);
    out.put("leave", leave);
    out.put("expected", everyone.stream().filter(Store.Staff::active).count());
    // People whose check-in is accepted and who have not checked out yet.
    out.put("inNow", store.db.sql("""
        SELECT s.id, s.name, a.check_in AS since
        FROM attendance a JOIN staff s ON s.tenant_id = a.tenant_id AND s.id = a.staff_id
        WHERE a.tenant_id = :tenant AND a.work_date = :today AND a.status IS NOT NULL AND a.check_in IS NOT NULL
          AND a.check_out IS NULL AND s.active
        ORDER BY a.check_in, s.name""").param("today", today).query().listOfRows());
    out.put("week", week(today));
    out.put("toPay", payroll.month(YearMonth.from(today)).stream().filter(r -> !r.status().equals("PAID")).mapToInt(r -> r.slip().net()).sum());
    out.put("advances", everyone.stream().mapToInt(Store.Staff::advance).sum());
    out.put("staff", everyone);
    String body = json.writeValueAsString(out);
    store.redis.opsForValue().set(store.db.key(Store.HOME_CACHE), body, Duration.ofMinutes(1));
    return body;
  }

  /** The last seven days, oldest first, with how many people worked each day. Days with no marks count as zero. */
  private List<Map<String, Object>> week(LocalDate today) {
    var counts = new HashMap<String, Integer>();
    store.db.sql("""
        SELECT work_date AS day, COUNT(*) AS present FROM attendance
        WHERE tenant_id = :tenant AND work_date BETWEEN :from AND :to AND status IN ('P','L','H') GROUP BY work_date""")
        .param("from", today.minusDays(6)).param("to", today).query().listOfRows()
        .forEach(r -> counts.put(r.get("day").toString(), ((Number) r.get("present")).intValue()));
    var days = new ArrayList<Map<String, Object>>();
    for (int back = 6; back >= 0; back--) {
      String day = today.minusDays(back).toString();
      days.add(Map.of("date", day, "present", counts.getOrDefault(day, 0)));
    }
    return days;
  }
}
