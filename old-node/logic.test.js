const test = require('node:test');
const assert = require('node:assert');
const { payslip, distance } = require('./logic.js');

const rules = { lateFine: 50 };
const days = (marks) =>
  Object.fromEntries(marks.map((m, i) => [`2026-12-${String(i + 1).padStart(2, '0')}`, { x: m }]));

test('monthly: absent, half day, late fine, overtime', () => {
  const att = days([{ s: 'A' }, { s: 'H' }, { s: 'L' }, { s: 'P', ot: 8 }]);
  const slip = payslip({ id: 'x', type: 'monthly', rate: 18000 }, att, '2026-12', rules);
  assert.strictEqual(slip.base, 17100);
  assert.strictEqual(slip.overtime, 600);
  assert.strictEqual(slip.fine, 50);
  assert.strictEqual(slip.net, 17650);
});

test('daily: paid only for days worked, other months ignored', () => {
  const att = { ...days([{ s: 'P' }, { s: 'H' }, { s: 'A' }, { s: 'V' }]), '2026-11-30': { x: { s: 'P' } } };
  const slip = payslip({ id: 'x', type: 'daily', rate: 500 }, att, '2026-12', rules);
  assert.strictEqual(slip.net, 750);
});

test('advance recovery never exceeds installment, balance or pay', () => {
  const att = days([{ s: 'P' }]);
  const base = { id: 'x', type: 'daily', rate: 500 };
  assert.strictEqual(payslip({ ...base, advance: 5000, installment: 1000 }, att, '2026-12', rules).net, 0);
  assert.strictEqual(payslip({ ...base, advance: 200, installment: 1000 }, att, '2026-12', rules).net, 300);
});

test('distance in metres', () => {
  assert.strictEqual(distance({ lat: 0, lng: 0 }, { lat: 0, lng: 0 }), 0);
  assert.ok(Math.abs(distance({ lat: 0, lng: 0 }, { lat: 0.001, lng: 0 }) - 111) <= 1);
});
