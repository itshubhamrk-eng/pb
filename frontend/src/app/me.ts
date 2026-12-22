import { Component, inject, signal } from '@angular/core';
import { Api, Mark, NAMES, hours, locate, money } from './api';

interface Me {
  name: string; shift: string | null; off: string | null; today: Mark; canCheckOut: boolean;
  slips: { month: string; base: number; overtime: number; bonus: number; fine: number; deduction: number; advance: number; net: number }[];
}

@Component({
  template: `
    @if (me(); as m) {
      <header><h1>{{ m.name }}</h1><button class="small" (click)="api.logout()">Log out</button></header>
      <div class="card">
        @if (m.today.pending) { <span class="wa">Waiting for owner approval</span> }
        @else if (m.today.checkIn) { <span class="ok">Checked in at {{ m.today.checkIn }}</span> }
        @else if (m.today.status) { Marked {{ names[m.today.status] }} }
        @else { Not checked in }
        @if (m.today.checkOut) { <br>Checked out at {{ m.today.checkOut }} }
        @if (m.today.workedMinutes != null) { · {{ hours(m.today.workedMinutes) }} }
        <br><span class="mu">{{ m.off || m.shift || '' }}</span>
      </div>
      @if (!m.today.pending && !m.today.status && !m.canCheckOut) {
        <div class="card"><label for="selfie">Selfie (required)</label><input #selfie id="selfie" type="file" accept="image/*" capture="user">
          <button class="pri" (click)="checkIn(selfie)">Check in</button></div>
      }
      @if (m.canCheckOut) { <button class="pri" (click)="checkOut()">Check out</button> }
      <h2>My payslips</h2>
      @for (p of m.slips; track p.month) {
        <div class="card"><div class="row"><span>{{ p.month }}</span><b>{{ money(p.net) }}</b></div>
          <button class="small" (click)="api.file('/api/me/payslips/' + p.month, 'payslip-' + p.month + '.pdf')">Download PDF</button>
          <div class="mu">Base {{ money(p.base) }} · OT {{ money(p.overtime) }} · Bonus {{ money(p.bonus) }} · Fine −{{ money(p.fine) }} · Deduction −{{ money(p.deduction) }} · Advance −{{ money(p.advance) }}</div></div>
      }
      @empty { <div class="card mu">No payslips yet.</div> }
    }`,
})
export class MyPage {
  api = inject(Api);
  names = NAMES;
  money = money;
  hours = hours;
  me = signal<Me | null>(null);

  constructor() { this.api.call<Me>('GET', '/api/me').then((m) => this.me.set(m)); }

  private async send(url: string) {
    this.api.toast('Checking location…');
    const here = await locate();
    const me = await this.api.call<Me>('POST', url, here ?? {});
    this.me.set(me);
    return me;
  }

  async checkIn(selfie: HTMLInputElement) {
    if (!selfie.files?.length) return this.api.toast('Take a selfie first');
    const me = await this.send('/api/me/checkin');
    this.api.toast(me.today.checkIn ? 'Checked in' : 'Sent to owner for approval');
  }

  async checkOut() {
    if (!confirm('Check out now?')) return;
    await this.send('/api/me/checkout');
    this.api.toast('Checked out');
  }
}
