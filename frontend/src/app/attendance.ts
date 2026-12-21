import { Component, inject, signal } from '@angular/core';
import { Api, Mark, NAMES, today } from './api';

interface Row { id: number; name: string; mark: Mark }

@Component({
  template: `
    <header><h1>Attendance</h1><input type="date" aria-label="Date" [value]="date" [max]="max" (change)="pick($any($event.target).value)"></header>
    @for (r of rows(); track r.id) {
      <div class="card">
        <div class="row"><span>{{ r.name }}</span><span class="mu">OT hours
          <input type="number" min="0" max="16" step="0.5" style="width:64px;padding:3px 6px" [value]="r.mark.otHours ?? 0"
            (change)="save(r, r.mark.status, +$any($event.target).value)"></span></div>
        <div class="row marks">
          @for (k of codes; track k) {
            <button type="button" [title]="names[k]" [attr.aria-label]="names[k]" [class.on]="r.mark.status === k"
              (click)="save(r, r.mark.status === k ? null : k, r.mark.otHours ?? 0)">{{ k }}</button>
          }
          <span class="mu">{{ r.mark.status ? names[r.mark.status] : 'Not marked' }}</span>
        </div>
      </div>
    } @empty { <div class="card mu">Add staff from Home first.</div> }
    <button class="pri" (click)="allPresent()">Mark unmarked as present</button>`,
})
export class Attendance {
  private api = inject(Api);
  names = NAMES;
  codes = Object.keys(NAMES);
  max = today();
  date = today();
  rows = signal<Row[]>([]);

  constructor() { this.load(); }

  async load() { this.rows.set(await this.api.call<Row[]>('GET', `/api/attendance/${this.date}`)); }

  pick(date: string) {
    if (!date) return;
    this.date = date;
    this.load();
  }

  async save(row: Row, status: string | null | undefined, otHours: number) {
    try {
      await this.api.call('PUT', `/api/attendance/${this.date}/${row.id}`, { status: status ?? null, otHours });
    } finally {
      await this.load();
    }
  }

  async allPresent() {
    await this.api.call('POST', `/api/attendance/${this.date}/all-present`, {});
    await this.load();
  }
}
