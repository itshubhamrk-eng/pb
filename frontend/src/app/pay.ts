import { Component, computed, inject, signal } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { Api, PayRow, download, money, today } from './api';

@Component({
  template: `
    <header><h1>{{ report ? 'Reports' : 'Salary' }}</h1>
      <input type="month" aria-label="Month" [value]="month" [max]="max" (change)="pick($any($event.target).value)"></header>
    @for (r of rows(); track r.id) {
      <div class="card">
        @if (report) {
          <div class="row"><span>{{ r.name }}</span><span>{{ r.slip.days.present + r.slip.days.late + r.slip.days.half }} days worked</span></div>
          <div class="mu">Late {{ r.slip.days.late }} · Half {{ r.slip.days.half }} · Absent {{ r.slip.days.absent }} · OT {{ r.slip.days.otHours }}h · Advance due {{ money(r.advanceDue) }}</div>
        } @else {
          <div class="row"><span><b>{{ r.name }}</b> <span [class]="r.paid ? 'ok' : 'wa'">{{ r.paid ? 'Paid' : 'Draft' }}</span></span><b>{{ money(r.slip.net) }}</b></div>
          <div class="mu">Base {{ money(r.slip.base) }} · OT {{ money(r.slip.overtime) }} · Fine −{{ money(r.slip.fine) }} · Advance −{{ money(r.slip.advance) }}<br>
            P {{ r.slip.days.present }} · L {{ r.slip.days.late }} · H {{ r.slip.days.half }} · A {{ r.slip.days.absent }} · Leave {{ r.slip.days.leave }}</div>
          <button class="small" (click)="copy(r)">Copy payslip</button>
        }
      </div>
    } @empty { <div class="card mu">Add staff from Home first.</div> }
    @if (report) {
      <button class="pri" (click)="csv()">Download CSV</button>
    } @else {
      <div class="card row"><span>Month total</span><span>{{ money(total()) }}</span></div>
      @if (unpaid().length) { <button class="pri" (click)="payAll()">Mark all as paid</button> }
    }`,
})
export class Pay {
  private api = inject(Api);
  report = !!inject(ActivatedRoute).snapshot.data['report'];
  money = money;
  max = today().slice(0, 7);
  month = this.max;
  rows = signal<PayRow[]>([]);
  unpaid = computed(() => this.rows().filter((r) => !r.paid));
  total = computed(() => this.rows().reduce((t, r) => t + r.slip.net, 0));

  constructor() { this.load(); }

  async load() { this.rows.set(await this.api.call<PayRow[]>('GET', `/api/payroll/${this.month}`)); }

  pick(month: string) {
    if (!month) return;
    this.month = month;
    this.load();
  }

  async payAll() {
    const sum = this.unpaid().reduce((t, r) => t + r.slip.net, 0);
    if (!confirm(`Mark ${this.unpaid().length} salaries (${money(sum)}) as paid for ${this.month}? This locks them and reduces advance balances. No money is sent.`)) return;
    await this.api.call('POST', `/api/payroll/${this.month}/pay`, {});
    await this.load();
    this.api.toast('Salaries marked as paid');
  }

  async copy(r: PayRow) {
    const p = r.slip;
    const text = `Payslip ${this.month}\n${r.name}\nBase: ${money(p.base)}\nOvertime: ${money(p.overtime)}\nLate fine: -${money(p.fine)}\nAdvance: -${money(p.advance)}\nNet: ${money(p.net)}`;
    try { await navigator.clipboard.writeText(text); this.api.toast('Payslip copied'); } catch { alert(text); }
  }

  csv() {
    // A leading quote stops spreadsheet programs running a name as a formula.
    const cell = (v: unknown) => `"${String(v).replace(/^[=+\-@]/, "'$&").replace(/"/g, '""')}"`;
    const rows: unknown[][] = [['Name', 'Present', 'Late', 'Half', 'Absent', 'Leave', 'OT hours', 'Net pay']];
    for (const r of this.rows()) {
      const d = r.slip.days;
      rows.push([r.name, d.present, d.late, d.half, d.absent, d.leave, d.otHours, r.slip.net]);
    }
    download(`staffbook-${this.month}.csv`, rows.map((r) => r.map(cell).join(',')).join('\n'), 'text/csv');
  }
}
