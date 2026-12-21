import { Component, inject, signal } from '@angular/core';
import { Api, Mark, NAMES, locate, money } from './api';

interface Me { name: string; today: Mark; slips: { month: string; net: number }[] }

@Component({
  template: `
    @if (me(); as m) {
      <header><h1>{{ m.name }}</h1><button class="small" (click)="api.logout()">Log out</button></header>
      <div class="card">
        @if (m.today.pending) { <span class="wa">Waiting for owner approval</span> }
        @else if (m.today.checkIn) { <span class="ok">Checked in at {{ m.today.checkIn }}</span> }
        @else if (m.today.status) { Marked {{ names[m.today.status] }} }
        @else { Not checked in }
      </div>
      @if (!m.today.pending && !m.today.status) {
        <div class="card"><label for="selfie">Selfie (required)</label><input #selfie id="selfie" type="file" accept="image/*" capture="user">
          <button class="pri" (click)="checkIn(selfie)">Check in</button></div>
      }
      <h2>My payslips</h2>
      @for (p of m.slips; track p.month) { <div class="card row"><span>{{ p.month }}</span><span>{{ money(p.net) }}</span></div> }
      @empty { <div class="card mu">No payslips yet.</div> }
    }`,
})
export class MyPage {
  api = inject(Api);
  names = NAMES;
  money = money;
  me = signal<Me | null>(null);

  constructor() { this.api.call<Me>('GET', '/api/me').then((m) => this.me.set(m)); }

  async checkIn(selfie: HTMLInputElement) {
    if (!selfie.files?.length) return this.api.toast('Take a selfie first');
    this.api.toast('Checking location…');
    const here = await locate();
    const me = await this.api.call<Me>('POST', '/api/me/checkin', here ?? {});
    this.me.set(me);
    this.api.toast(me.today.checkIn ? 'Checked in' : 'Sent to owner for approval');
  }
}
