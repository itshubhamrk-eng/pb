import { Component, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { Api, Shift } from './api';

const DAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];

/** Shifts and holidays, shown on the settings screen. */
@Component({
  selector: 'schedule-settings',
  imports: [FormsModule],
  template: `
    <h2>Shifts</h2>
    @for (s of shifts(); track s.id) {
      <div class="card row"><span>{{ s.name }} {{ s.start }}–{{ s.end }}<br><span class="mu">Late after {{ s.graceMinutes }} min · Off: {{ s.weeklyOff ? days[s.weeklyOff - 1] : 'none' }}</span></span>
        <button class="small" (click)="removeShift(s)">Remove</button></div>
    }
    <form class="card" #f="ngForm" (ngSubmit)="addShift(f)">
      <label>Shift name</label><input name="name" ngModel required maxlength="30">
      <label>Start</label><input name="start" type="time" ngModel required>
      <label>End</label><input name="end" type="time" ngModel required>
      <label>Late after (minutes)</label><input name="graceMinutes" type="number" min="0" max="240" [ngModel]="10" required>
      <label>Weekly off</label><select name="weeklyOff" [ngModel]="7"><option [ngValue]="null">None</option>
        @for (d of days; track d) { <option [ngValue]="$index + 1">{{ d }}</option> }</select>
      <button class="pri" [disabled]="f.invalid">Add shift</button>
    </form>
    <h2>Holidays</h2>
    @for (h of holidays(); track h.day) {
      <div class="card row"><span>{{ h.name }}<br><span class="mu">{{ h.day }}</span></span><button class="small" (click)="removeHoliday(h.day)">Remove</button></div>
    }
    <form class="card" #h="ngForm" (ngSubmit)="addHoliday(h)">
      <label>Date</label><input name="day" type="date" ngModel required>
      <label>Name</label><input name="name" ngModel required maxlength="40">
      <button class="pri" [disabled]="h.invalid">Add holiday</button>
    </form>`,
})
export class ScheduleSettings {
  private api = inject(Api);
  days = DAYS;
  shifts = signal<Shift[]>([]);
  holidays = signal<{ day: string; name: string }[]>([]);

  constructor() { this.load(); }

  async load() {
    this.shifts.set(await this.api.call<Shift[]>('GET', '/api/shifts'));
    this.holidays.set(await this.api.call('GET', '/api/holidays'));
  }

  async addShift(form: NgForm) {
    await this.api.call('POST', '/api/shifts', form.value);
    form.resetForm({ graceMinutes: 10, weeklyOff: 7 });
    await this.load();
  }

  async removeShift(s: Shift) {
    if (!confirm(`Remove shift ${s.name}? Staff on it will have no shift.`)) return;
    await this.api.call('DELETE', `/api/shifts/${s.id}`);
    await this.load();
  }

  async addHoliday(form: NgForm) {
    await this.api.call('POST', '/api/holidays', form.value);
    form.resetForm();
    await this.load();
  }

  async removeHoliday(day: string) {
    await this.api.call('DELETE', `/api/holidays/${day}`);
    await this.load();
  }
}
