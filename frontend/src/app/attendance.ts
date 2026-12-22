import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, Mark, NAMES, hours, today } from './api';
import { Approvals } from './approvals';

interface Row { id: number; name: string; off: string | null; shift: string | null; selfie: boolean; mark: Mark }

@Component({
  imports: [FormsModule, Approvals],
  template: `
    <header><h1>Attendance</h1><input type="date" aria-label="Date" [value]="date" [max]="max" (change)="pick($any($event.target).value)"></header>
    @if (api.user()?.manager) { <approvals (changed)="load()" /> }
    @for (r of rows(); track r.id) {
      <div class="card">
        <div class="row"><span>{{ r.name }}<br><span class="mu">{{ r.off || r.shift || 'No shift' }}</span></span><span class="mu">OT hours
          <input type="number" min="0" max="16" step="0.5" style="width:64px;padding:3px 6px" [value]="r.mark.otHours ?? 0"
            (change)="save(r, { otHours: +$any($event.target).value })"></span></div>
        <div class="row marks">
          @for (k of codes; track k) {
            <button type="button" [title]="names[k]" [attr.aria-label]="names[k]" [class.on]="r.mark.status === k"
              (click)="save(r, { status: r.mark.status === k ? null : k })">{{ k }}</button>
          }
          <span class="mu">{{ r.mark.status ? names[r.mark.status] : 'Not marked' }}</span>
        </div>
        <div class="mu">In {{ r.mark.checkIn || '–' }} · Out {{ r.mark.checkOut || '–' }}
          @if (r.mark.workedMinutes != null) { · {{ hours(r.mark.workedMinutes) }} }
          @if (r.mark.checkIn && !r.mark.checkOut && date < max) { <span class="wa">· no check-out</span> }
          @if (r.mark.pending) { <br><span class="wa">Waiting: {{ r.mark.pending }}</span> }
          @if (r.mark.note) { <br>Note: {{ r.mark.note }} }
        </div>
        @if (editing === r.id) {
          <form #f="ngForm" (ngSubmit)="saveTimes(r, f.value)">
            <label>Check-in</label><input name="checkIn" type="time" [ngModel]="r.mark.checkIn">
            <label>Check-out</label><input name="checkOut" type="time" [ngModel]="r.mark.checkOut">
            <button class="pri">Save times</button>
          </form>
        }
        @if (r.selfie) {
          <button type="button" class="small" (click)="showing = showing === r.id ? 0 : r.id">{{ showing === r.id ? 'Hide selfie' : 'Selfie' }}</button>
          @if (showing === r.id) { <img [src]="'/api/attendance/' + date + '/' + r.id + '/selfie'" [alt]="'Selfie of ' + r.name" style="display:block;max-width:100%;border-radius:8px;margin:6px 0"> }
        }
        <button type="button" class="small" (click)="editing = editing === r.id ? 0 : r.id">{{ editing === r.id ? 'Close' : 'Edit times' }}</button>
      </div>
    } @empty { <div class="card mu">No staff to show.</div> }
    <button class="pri" (click)="allPresent()">Mark unmarked as present</button>`,
})
export class Attendance {
  api = inject(Api);
  names = NAMES;
  codes = Object.keys(NAMES);
  hours = hours;
  max = today();
  date = today();
  editing = 0;
  showing = 0;
  rows = signal<Row[]>([]);

  constructor() { this.load(); }

  async load() { this.rows.set(await this.api.call<Row[]>('GET', `/api/attendance/${this.date}`)); }

  pick(date: string) {
    if (!date) return;
    this.date = date;
    this.editing = 0;
    this.load();
  }

  async saveTimes(r: Row, value: { checkIn?: string; checkOut?: string }) {
    await this.save(r, { checkIn: value.checkIn || null, checkOut: value.checkOut || null });
    this.editing = 0;
  }

  /** Changing something already recorded needs a reason, which goes into the history. */
  async save(r: Row, change: { status?: string | null; otHours?: number; checkIn?: string | null; checkOut?: string | null }) {
    const m = r.mark;
    const body = { status: m.status ?? null, otHours: m.otHours ?? 0, checkIn: m.checkIn ?? null, checkOut: m.checkOut ?? null, ...change };
    const correction = (['status', 'checkIn', 'checkOut'] as const).some((k) => m[k] != null && m[k] !== body[k]);
    const reason = correction ? prompt(`Reason for changing ${r.name}'s record?`)?.trim() : null;
    try {
      if (!correction || reason) await this.api.call('PUT', `/api/attendance/${this.date}/${r.id}`, { ...body, reason });
    } finally {
      await this.load();
    }
  }

  async allPresent() {
    await this.api.call('POST', `/api/attendance/${this.date}/all-present`, {});
    await this.load();
  }
}
