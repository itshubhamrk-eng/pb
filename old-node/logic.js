// Payroll rules. Pure functions, shared by the app and the tests.
// Attendance codes: P present, L late, H half day, A absent, V paid leave.
(function (root) {
  const MONTH_DAYS = 30;
  const SHIFT_HOURS = 8;

  function summary(attendance, staffId, month) {
    const s = { P: 0, L: 0, H: 0, A: 0, V: 0, ot: 0 };
    for (const [date, day] of Object.entries(attendance)) {
      const mark = date.startsWith(month) && day[staffId];
      if (!mark) continue;
      if (mark.s) s[mark.s]++;
      s.ot += mark.ot || 0;
    }
    return s;
  }

  // Monthly staff lose pay for absent and half days; unmarked days cost nothing.
  // Daily staff earn only for days they worked.
  function payslip(staff, attendance, month, rules) {
    const s = summary(attendance, staff.id, month);
    const monthly = staff.type === 'monthly';
    const dayRate = monthly ? staff.rate / MONTH_DAYS : staff.rate;
    const base = monthly
      ? Math.max(0, staff.rate - dayRate * (s.A + s.H * 0.5))
      : dayRate * (s.P + s.L + s.H * 0.5);
    const overtime = Math.round((dayRate / SHIFT_HOURS) * s.ot);
    const gross = Math.round(base) + overtime;
    const fine = Math.min(gross, s.L * rules.lateFine);
    const advance = Math.min(gross - fine, staff.installment || 0, staff.advance || 0);
    return { base: Math.round(base), overtime, fine, advance, net: gross - fine - advance, days: s };
  }

  // Distance in metres between two {lat, lng} points.
  function distance(a, b) {
    const rad = (d) => (d * Math.PI) / 180;
    const h = Math.sin(rad(b.lat - a.lat) / 2) ** 2 +
      Math.cos(rad(a.lat)) * Math.cos(rad(b.lat)) * Math.sin(rad(b.lng - a.lng) / 2) ** 2;
    return Math.round(12742000 * Math.asin(Math.sqrt(h)));
  }

  const api = { summary, payslip, distance };
  if (typeof module !== 'undefined') module.exports = api;
  else root.Payroll = api;
})(this);
