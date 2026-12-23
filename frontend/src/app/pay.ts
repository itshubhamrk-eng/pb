import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { Adjustment, Api, PayRow, download, hours, money, today } from './api';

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
          <div class="row"><span><b>{{ r.name }}</b>&ngsp;<span [class]="r.status === 'PAID' ? 'ok' : 'wa'">{{ label[r.status] }}{{ r.paidOn ? ' on ' + r.paidOn : '' }}</span></span><b>{{ money(r.slip.net) }}</b></div>
          <div class="mu">{{ money(r.rate) }} {{ r.type }}@if (r.type === 'hourly') { · {{ hours(r.slip.workedMinutes) }} worked }<br>Base {{ money(r.slip.base) }} · OT {{ money(r.slip.overtime) }} · Bonus {{ money(r.slip.bonus) }} · Fine −{{ money(r.slip.fine) }} · @if (r.slip.pf + r.slip.esi + r.slip.pt) { PF −{{ money(r.slip.pf) }} · ESI −{{ money(r.slip.esi) }} · Prof. tax −{{ money(r.slip.pt) }} · } Deduction −{{ money(r.slip.deduction) }} · Advance −{{ money(r.slip.advance) }}<br>
            P {{ r.slip.days.present }} · L {{ r.slip.days.late }} · H {{ r.slip.days.half }} · A {{ r.slip.days.absent }} · Leave {{ r.slip.days.leave }}</div>
          @for (a of r.adjustments; track a.id) {
            <div class="row mu"><span>{{ a.kind === 'BONUS' ? 'Bonus' : 'Deduction' }} {{ money(a.amount) }}: {{ a.reason }}</span>
              @if (r.status === 'DRAFT') { <button class="small" (click)="removeEntry(a)">Remove</button> }</div>
          }
          @if (adding === r.id) {
            <form #f="ngForm" (ngSubmit)="addEntry(r, f)">
              <label>Type</label><select name="kind" ngModel="BONUS"><option value="BONUS">Bonus</option><option value="DEDUCTION">Deduction</option></select>
              <label>Amount (₹)</label><input name="amount" type="number" min="1" ngModel required>
              <label>Reason</label><input name="reason" ngModel required maxlength="200">
              <button class="pri" [disabled]="f.invalid">Save entry</button>
            </form>
          }
          @if (r.status === 'DRAFT') { <button class="small" (click)="adding = adding === r.id ? 0 : r.id">{{ adding === r.id ? 'Close' : 'Add bonus or deduction' }}</button> }
          <button class="small" (click)="copy(r)">Copy payslip</button>
          @if (r.status !== 'DRAFT') { <button class="small" (click)="api.file('/api/payroll/' + month + '/payslips/' + r.id, 'payslip-' + r.name + '-' + month + '.pdf')">Payslip PDF</button> }
        }
      </div>
    } @empty { <div class="card mu">Add staff from Home first.</div> }
    @if (report) {
      <button class="pri" (click)="csv()">Download CSV</button>
      <button class="pri" (click)="statutory()">PF, ESI and tax report (CSV)</button>
      <button class="pri" (click)="payout()">Bank payout file (CSV)</button>
      <div class="card mu">The payout file lists finalised, unpaid salaries with account details, for your bank's bulk payment upload. This app sends no money. Your bank may need its own column layout.</div>
    } @else {
      <div class="card row"><span>Month total</span><span>{{ money(total()) }}</span></div>
      @if (count('DRAFT') && month <= max) { <button class="pri" (click)="finalise()">Finalise salaries</button> }
      @if (count('FINALISED')) {
        <button class="pri" (click)="payAll()">Mark finalised as paid</button>
        <button (click)="reopen()" style="width:100%;margin-top:6px">Reopen to make changes</button>
      }
    }`,
})
export class Pay {
  api = inject(Api);
  label = { DRAFT: 'Draft', FINALISED: 'Finalised', PAID: 'Paid' };
  hours = hours;
  report = !!inject(ActivatedRoute).snapshot.data['report'];
  money = money;
  max = today().slice(0, 7);
  adding = 0;
  month = this.max;
  rows = signal<PayRow[]>([]);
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

  count(status: PayRow['status']) { return this.rows().filter((r) => r.status === status).length; }

  private sum(status: PayRow['status']) {
    return money(this.rows().filter((r) => r.status === status).reduce((t, r) => t + r.slip.net, 0));
  }

  private async step(step: string, done: string) {
    await this.api.call('POST', `/api/payroll/${this.month}/${step}`, {});
    await this.load();
    this.api.toast(done);
  }

  async finalise() {
    if (!confirm(`Finalise ${this.count('DRAFT')} salaries (${this.sum('DRAFT')}) for ${this.month}? Figures and attendance are frozen and advance balances reduced. You can reopen until they are marked paid.`)) return;
    await this.step('finalise', 'Salaries finalised');
  }

  async reopen() {
    if (!confirm(`Reopen ${this.count('FINALISED')} finalised salaries for ${this.month}? They go back to draft.`)) return;
    await this.step('reopen', 'Salaries reopened');
  }

  async payAll() {
    if (!confirm(`Mark ${this.count('FINALISED')} salaries (${this.sum('FINALISED')}) as paid for ${this.month}? This cannot be undone. No money is sent.`)) return;
    await this.step('pay', 'Salaries marked as paid');
  }

  async copy(r: PayRow) {
    const p = r.slip;
    const text = `Payslip ${this.month}\n${r.name}\nBase: ${money(p.base)}\nOvertime: ${money(p.overtime)}\nBonus: ${money(p.bonus)}\nLate fine: -${money(p.fine)}\nPF: -${money(p.pf)}\nESI: -${money(p.esi)}\nProfessional tax: -${money(p.pt)}\nDeduction: -${money(p.deduction)}\nAdvance: -${money(p.advance)}\nNet: ${money(p.net)}`;
    try { await navigator.clipboard.writeText(text); this.api.toast('Payslip copied'); } catch { alert(text); }
  }

  private save(name: string, rows: unknown[][]) {
    // A leading quote stops spreadsheet programs running a name as a formula.
    const cell = (v: unknown) => `"${String(v).replace(/^[=+\-@]/, "'$&").replace(/"/g, '""')}"`;
    download(`${name}-${this.month}.csv`, rows.map((r) => r.map(cell).join(',')).join('\n'), 'text/csv');
  }

  statutory() {
    const rows: unknown[][] = [['Name', 'UAN', 'ESI number', 'Gross pay', 'Employee PF', 'Employer PF', 'Employee ESI', 'Employer ESI', 'Professional tax', 'Status']];
    for (const r of this.rows()) {
      const p = r.slip;
      rows.push([r.name, r.ids.uan, r.ids.esiNumber, p.base + p.overtime + p.bonus, p.pf, p.employerPf, p.esi, p.employerEsi, p.pt, this.label[r.status]]);
    }
    this.save('staffbook-pf-esi', rows);
  }

  payout() {
    const due = this.rows().filter((r) => r.status === 'FINALISED' && r.slip.net > 0);
    if (!due.length) return this.api.toast('No finalised, unpaid salaries in this month');
    const rows: unknown[][] = [['Name', 'Account number', 'IFSC', 'UPI ID', 'Amount', 'Note']];
    for (const r of due) rows.push([r.name, r.ids.bankAccount, r.ids.ifsc, r.ids.upi, r.slip.net, `Salary ${this.month}`]);
    this.save('staffbook-payout', rows);
  }

  csv() {
    const rows: unknown[][] = [['Name', 'Present', 'Late', 'Half', 'Absent', 'Leave', 'OT hours', 'Bonus', 'Deduction', 'Net pay', 'Status']];
    for (const r of this.rows()) {
      const d = r.slip.days;
      rows.push([r.name, d.present, d.late, d.half, d.absent, d.leave, d.otHours, r.slip.bonus, r.slip.deduction, r.slip.net, this.label[r.status]]);
    }
    this.save('staffbook', rows);
  }
}
