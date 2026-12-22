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
    String cached = store.redis.opsForValue().get(Store.HOME_CACHE);
    if (cached != null && cached.startsWith("{\"date\":\"" + today)) return cached;
    var everyone = store.everyone();
    var pending = new ArrayList<Map<String, Object>>();
    int present = 0, absent = 0, late = 0;
    for (var s : everyone) {
      var mark = store.mark(s.id(), today);
      LocalDate day = mark.get("pending") != null ? today : today.minusDays(1);
      Object note = store.mark(s.id(), day).get("pending");
      if (note != null) pending.add(Map.of("id", s.id(), "name", s.name(), "note", note, "date", day.toString(),
          "selfie", store.hasSelfie(s.id(), day)));
      String status = (String) mark.get("status");
      if (status != null && "PLH".contains(status)) present++;
      if ("A".equals(status)) absent++;
      if ("L".equals(status)) late++;
    }
    var out = new LinkedHashMap<String, Object>();
    out.put("date", today.toString());
    out.put("present", present);
    out.put("absent", absent);
    out.put("late", late);
    out.put("toPay", payroll.month(YearMonth.from(today)).stream().filter(r -> !r.status().equals("PAID")).mapToInt(r -> r.slip().net()).sum());
    out.put("advances", everyone.stream().mapToInt(Store.Staff::advance).sum());
    out.put("pending", pending);
    out.put("staff", everyone);
    String body = json.writeValueAsString(out);
    store.redis.opsForValue().set(Store.HOME_CACHE, body, Duration.ofMinutes(1));
    return body;
  }
}
