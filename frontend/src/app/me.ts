import { Component, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { Api, Mark, NAMES, hours, locate, money, photo, today } from './api';
import { T, lang, t, toggleLang } from './i18n';
import { ChangePassword } from './password';

interface Me {
  name: string; shift: string | null; off: string | null; today: Mark; canCheckOut: boolean; consent: boolean; selfieDays: number;
  leave: { allowance: number; used: number; requests: { id: number; fromDate: string; toDate: string; reason: string; status: string }[] };
  notices: { id: number; day: string; kind: string; detail: string; seen: boolean }[];
  slips: { month: string; base: number; overtime: number; bonus: number; fine: number; pf: number; esi: number; pt: number; deduction: number; advance: number; net: number }[];
}

const KINDS: Record<string, string> = {
  LEAVE_APPROVED: 'Leave approved', LEAVE_REJECTED: 'Leave rejected', CHECKIN_APPROVED: 'Check-in approved',
  CHECKIN_REJECTED: 'Check-in rejected', SALARY_PAID: 'Salary paid',
};
const LABELS: Record<string, string> = { PENDING: 'Waiting', APPROVED: 'Approved', REJECTED: 'Rejected' };

@Component({
  imports: [T, ChangePassword, FormsModule],
  template: `
    @if (me(); as m) {
      <header><h1>{{ m.name }}</h1><span>
        <button class="small" (click)="toggleLang()">{{ lang() === 'hi' ? 'English' : 'हिन्दी' }}</button>
        <button class="small" (click)="api.logout()">{{ 'Log out' | t }}</button></span></header>
      @if (m.notices.length) {
        <h2>{{ 'Alerts' | t }}</h2>
        <div class="card">
          @for (n of m.notices; track n.id) {
            <div [style.font-weight]="n.seen ? 'normal' : 'bold'">{{ kinds[n.kind] | t }} · {{ n.detail }} <span class="mu">{{ n.day }}</span></div>
          }
          @if (unseen(m)) { <button class="small" (click)="seen()">{{ 'Mark as read' | t }}</button> }
        </div>
      }
      @if (!m.consent) {
        <div class="card"><b>{{ 'Before you start' | t }}</b>
          <p>{{ 'To record your attendance, this app saves a selfie, your location and the time whenever you check in or out. Your employer can see them.' | t }}
            {{ days('Selfies are deleted after {n} days.', m.selfieDays) }}</p>
          <button class="pri" (click)="agree()">{{ 'I agree' | t }}</button></div>
      } @else {
        <div class="card">
          @if (m.today.pending) { <span class="wa">{{ 'Waiting for owner approval' | t }}</span> }
          @else if (m.today.checkIn) { <span class="ok">{{ 'Checked in at' | t }} {{ m.today.checkIn }}</span> }
          @else if (m.today.status) { {{ 'Marked' | t }} {{ names[m.today.status] | t }} }
          @else { {{ 'Not checked in' | t }} }
          @if (m.today.checkOut) { <br>{{ 'Checked out at' | t }} {{ m.today.checkOut }} }
          @if (m.today.workedMinutes != null) { · {{ hours(m.today.workedMinutes) }} }
          <br><span class="mu">{{ m.off || m.shift || '' }}</span>
        </div>
        @if (!m.today.pending && !m.today.status && !m.canCheckOut) {
          <div class="card"><label for="selfie">{{ 'Selfie (required)' | t }}</label><input #selfie id="selfie" type="file" accept="image/*" capture="user">
            <button class="pri" (click)="checkIn(selfie)">{{ 'Check in' | t }}</button></div>
        }
        @if (m.canCheckOut) { <button class="pri" (click)="checkOut()">{{ 'Check out' | t }}</button> }
      }
      <h2>{{ 'Leave' | t }}</h2>
      <div class="card">{{ 'Paid leave used this year' | t }}: {{ m.leave.used }} / {{ m.leave.allowance }}
        @for (r of m.leave.requests; track r.id) {
          <div class="row"><span>{{ r.fromDate }} – {{ r.toDate }} · {{ status(r.status) }}<br><span class="mu">{{ r.reason }}</span></span>
            @if (r.status === 'PENDING') { <button class="small" (click)="cancelLeave(r.id)">{{ 'Cancel' | t }}</button> }</div>
        }
      </div>
      <form class="card" #l="ngForm" (ngSubmit)="askLeave(l)">
        <label>{{ 'From' | t }}</label><input name="from" type="date" [min]="min" ngModel required>
        <label>{{ 'To' | t }}</label><input name="to" type="date" [min]="min" ngModel required>
        <label>{{ 'Reason' | t }}</label><input name="reason" ngModel required maxlength="200">
        <button class="pri" [disabled]="l.invalid">{{ 'Ask for leave' | t }}</button>
      </form>
      <h2>{{ 'My payslips' | t }}</h2>
      @for (p of m.slips; track p.month) {
        <div class="card"><div class="row"><span>{{ p.month }}</span><b>{{ money(p.net) }}</b></div>
          <button class="small" (click)="api.file('/api/me/payslips/' + p.month, 'payslip-' + p.month + '.pdf')">{{ 'Download PDF' | t }}</button>
          <div class="mu">{{ 'Base' | t }} {{ money(p.base) }} · {{ 'OT' | t }} {{ money(p.overtime) }} · {{ 'Bonus' | t }} {{ money(p.bonus) }} · {{ 'Fine' | t }} −{{ money(p.fine) }} · @if (p.pf + p.esi + p.pt) { {{ 'PF' | t }} −{{ money(p.pf) }} · {{ 'ESI' | t }} −{{ money(p.esi) }} · {{ 'Tax' | t }} −{{ money(p.pt) }} · } {{ 'Deduction' | t }} −{{ money(p.deduction) }} · {{ 'Advance' | t }} −{{ money(p.advance) }}</div></div>
      }
      @empty { <div class="card mu">{{ 'No payslips yet.' | t }}</div> }
      <h2>{{ 'Change password' | t }}</h2>
      <change-password />
    }`,
})
export class MyPage {
  api = inject(Api);
  names = NAMES;
  money = money;
  hours = hours;
  kinds = KINDS;
  min = today();
  lang = lang;
  toggleLang = toggleLang;
  me = signal<Me | null>(null);

  constructor() { this.api.call<Me>('GET', '/api/me').then((m) => this.me.set(m)); }

  days(text: string, n: number) { return t(text).replace('{n}', String(n)); }

  unseen(m: Me) { return m.notices.some((n) => !n.seen); }

  /** Hindi has its own words for the three states; English shows friendlier ones than the stored codes. */
  status(code: string) { return lang() === 'hi' ? t(code) : LABELS[code]; }

  private async reload() { this.me.set(await this.api.call<Me>('GET', '/api/me')); }

  async seen() {
    await this.api.call('POST', '/api/me/notices/seen', {});
    await this.reload();
  }

  async askLeave(form: NgForm) {
    await this.api.call('POST', '/api/me/leave', form.value);
    form.resetForm();
    await this.reload();
    this.api.toast(t('Leave request sent'));
  }

  async cancelLeave(id: number) {
    await this.api.call('DELETE', `/api/me/leave/${id}`);
    await this.reload();
  }

  async agree() { this.me.set(await this.api.call<Me>('POST', '/api/me/consent', {})); }

  private async send(url: string, selfie?: string) {
    this.api.toast(t('Checking location…'));
    const here = await locate();
    const me = await this.api.call<Me>('POST', url, { ...here, selfie });
    this.me.set(me);
    return me;
  }

  async checkIn(input: HTMLInputElement) {
    const file = input.files?.[0];
    if (!file) return this.api.toast(t('Take a selfie first'));
    const selfie = await photo(file).catch(() => null);
    if (!selfie) return this.api.toast(t('That file is not a photo'));
    const me = await this.send('/api/me/checkin', selfie);
    this.api.toast(t(me.today.checkIn ? 'Checked in' : 'Sent to owner for approval'));
  }

  async checkOut() {
    if (!confirm(t('Check out now?'))) return;
    await this.send('/api/me/checkout');
    this.api.toast(t('Checked out'));
  }
}
