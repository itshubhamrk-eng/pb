package com.staffbook.time;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class WorkTimeTest {
  @Test
  void lateOnlyAfterGrace() {
    assertFalse(WorkTime.late("09:10", "09:00", 10));
    assertTrue(WorkTime.late("09:11", "09:00", 10));
    assertFalse(WorkTime.late("08:30", "09:00", 10));
  }

  @Test
  void halfDayWhenUnderHalfTheShift() {
    assertEquals("H", WorkTime.status("09:00", "13:29", "09:00", "18:00", 10, false));
    assertEquals("P", WorkTime.status("09:00", "13:30", "09:00", "18:00", 10, false));
    assertEquals("P", WorkTime.status("11:00", "12:00", "09:00", "18:00", 10, true));
  }

  @Test
  void nightShiftWrapsPastMidnight() {
    assertEquals(480, WorkTime.between("22:00", "06:00"));
    assertTrue(WorkTime.late("00:05", "22:00", 10));
    assertFalse(WorkTime.late("21:45", "22:00", 10));
    assertEquals("P", WorkTime.status("22:00", "06:00", "22:00", "06:00", 10, false));
  }
}
