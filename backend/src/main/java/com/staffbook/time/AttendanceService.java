package com.staffbook.time;

import com.staffbook.common.Store;
import java.time.LocalDate;
import org.springframework.stereotype.Service;

@Service
class AttendanceService {
  private final Store store;

  AttendanceService(Store store) {
    this.store = store;
  }

  String statusFor(Store.Staff s, LocalDate date, String checkIn, String checkOut) {
    var shift = store.shiftOf(s);
    return shift == null ? "P" : WorkTime.status(checkIn, checkOut, shift.start(), shift.end(), shift.graceMinutes(),
        store.dayOff(s, date) != null);
  }
}
