import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { Adjustment, Api, PayRow, download, money, today } from './api';

@Component({
  imports: [FormsModule],
  template: `
    <header><h1>{{ report ? 'Reports' : 'Salary' }}</h1>
      <input type="month" aria-label="Month" [value]="month" (change)="pick($any($event.target).value)"></header>
    @for (r of rows(); track r.id) {
      <div class="card">
        @if (report) {
          <div class="row"><span>{{ r.name }}</span><span>{{ r.slip.days.present + r.slip.days.late + r.slip.days.half }} days worked</span></div>
          <div class="mu">Late {{ r.slip.days.late }} · Half {{ r.slip.days.half }} · Absent {{ r.slip.days.absent }} · OT {{ r.slip.days.otHours }}h · Advance due {{ money(r.advanceDue) }}</div>
        } @else {
          <div class="row"><span><b>{{ r.name }}</b> <span [class]="r.paid ? 'ok' : 'wa'">{{ r.paid ? 'Paid' : 'Draft' }}</span></span><b>{{ money(r.slip.net) }}</b></div>
          <div class="mu">Base {{ money(r.slip.base) }} · OT {{ money(r.slip.overtime) }} · Bonus {{ money(r.slip.bonus) }} · Fine −{{ money(r.slip.fine) }} · Deduction −{{ money(r.slip.deduction) }} · Advance −{{ money(r.slip.advance) }}<br>
            P {{ r.slip.days.present }} · L {{ r.slip.days.late }} · H {{ r.slip.days.half }} · A {{ r.slip.days.absent }} · Leave {{ r.slip.days.leave }}</div>
          @for (a of r.adjustments; track a.id) {
            <div class="row mu"><span>{{ a.kind === 'BONUS' ? 'Bonus' : 'Deduction' }} {{ money(a.amount) }}: {{ a.reason }}</span>
              @if (!r.paid) { <button class="small" (click)="removeEntry(a)">Remove</button> }</div>
          }
          @if (adding === r.id) {
            <form #f="ngForm" (ngSubmit)="addEntry(r, f)">
              <label>Type</label><select name="kind" ngModel="BONUS"><option value="BONUS">Bonus</option><option value="DEDUCTION">Deduction</option></select>
              <label>Amount (₹)</label><input name="amount" type="number" min="1" ngModel required>
              <label>Reason</label><input name="reason" ngModel required maxlength="200">
              <button class="pri" [disabled]="f.invalid">Save entry</button>
            </form>
          }
          @if (!r.paid) { <button class="small" (click)="adding = adding === r.id ? 0 : r.id">{{ adding === r.id ? 'Close' : 'Add bonus or deduction' }}</button> }
          <button class="small" (click)="copy(r)">Copy payslip</button>
        }
      </div>
    } @empty { <div class="card mu">Add staff from Home first.</div> }
    @if (report) {
      <button class="pri" (click)="csv()">Download CSV</button>
    } @else {
      <div class="card row"><span>Month total</span><span>{{ money(total()) }}</span></div>
      @if (unpaid().length && month <= max) { <button class="pri" (click)="payAll()">Mark all as paid</button> }
    }`,
})
export class Pay {
  private api = inject(Api);
  report = !!inject(ActivatedRoute).snapshot.data['report'];
  money = money;
  max = today().slice(0, 7);
  adding = 0;
  month = this.max;
  rows = signal<PayRow[]>([]);
  unpaid = computed(() => this.rows().filter((r) => !r.paid));
  total = computed(() => this.rows().reduce((t, r) => t + r.slip.net, 0));

  constructor() { this.load(); }

  async load() { this.rows.set(await this.api.call<PayRow[]>('GET', `/api/payroll/${this.month}`)); }

  pick(month: string) {
    if (!month) return;
    this.month = month;
    this.adding = 0;
    this.load();
  }

  async addEntry(r: PayRow, form: NgForm) {
    await this.api.call('POST', `/api/payroll/${this.month}/adjustments`, { ...form.value, staffId: r.id });
    this.adding = 0;
    await this.load();
  }

  async removeEntry(a: Adjustment) {
    if (!confirm(`Remove this ${a.kind.toLowerCase()} of ${money(a.amount)}?`)) return;
    await this.api.call('DELETE', `/api/payroll/adjustments/${a.id}`);
    await this.load();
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
    const text = `Payslip ${this.month}\n${r.name}\nBase: ${money(p.base)}\nOvertime: ${money(p.overtime)}\nBonus: ${money(p.bonus)}\nLate fine: -${money(p.fine)}\nDeduction: -${money(p.deduction)}\nAdvance: -${money(p.advance)}\nNet: ${money(p.net)}`;
    try { await navigator.clipboard.writeText(text); this.api.toast('Payslip copied'); } catch { alert(text); }
  }

  csv() {
    // A leading quote stops spreadsheet programs running a name as a formula.
    const cell = (v: unknown) => `"${String(v).replace(/^[=+\-@]/, "'$&").replace(/"/g, '""')}"`;
    const rows: unknown[][] = [['Name', 'Present', 'Late', 'Half', 'Absent', 'Leave', 'OT hours', 'Bonus', 'Deduction', 'Net pay']];
    for (const r of this.rows()) {
      const d = r.slip.days;
      rows.push([r.name, d.present, d.late, d.half, d.absent, d.leave, d.otHours, r.slip.bonus, r.slip.deduction, r.slip.net]);
    }
    download(`staffbook-${this.month}.csv`, rows.map((r) => r.map(cell).join(',')).join('\n'), 'text/csv');
  }
}
