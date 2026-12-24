package com.staffbook.time;

import com.staffbook.common.Store;
import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
class LeaveService {
  private final Store store;
  private final Clock clock;

  LeaveService(Store store, Clock clock) {
    this.store = store;
    this.clock = clock;
  }

  /** Paid leave days marked in the current calendar year, whoever marked them. */
  int used(long staffId) {
    int year = LocalDate.now(clock).getYear();
    return store.db.sql("""
        SELECT COUNT(*) FROM attendance
        WHERE tenant_id = :tenant AND staff_id = :staff AND status = 'V' AND work_date BETWEEN :from AND :to""")
        .param("staff", staffId).param("from", LocalDate.of(year, 1, 1)).param("to", LocalDate.of(year, 12, 31)).query(Integer.class).single();
  }

  Map<String, Object> summary(long staffId) {
    var out = new LinkedHashMap<String, Object>();
    out.put("allowance", store.settings().leaveDays());
    out.put("used", used(staffId));
    out.put("requests", store.db.sql("""
        SELECT id, DATE_FORMAT(from_date, '%Y-%m-%d') AS fromDate, DATE_FORMAT(to_date, '%Y-%m-%d') AS toDate, reason, status
        FROM leave_request WHERE tenant_id = :tenant AND staff_id = :staff ORDER BY id DESC LIMIT 10""")
        .param("staff", staffId).query().listOfRows());
    return out;
  }
}
