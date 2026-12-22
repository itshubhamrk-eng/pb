import { Component, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, Staff, money } from './api';
import { EmployeeFields, details } from './details';

interface Summary {
  present: number; absent: number; late: number; toPay: number; advances: number;
  pending: { id: number; name: string; note: string; date: string; selfie: boolean }[]; staff: Staff[];
}

@Component({
  imports: [FormsModule, RouterLink, EmployeeFields],
  host: { '(window:focus)': 'load()' },
  template: `
    <header><h1>Home</h1><a class="btn small" routerLink="/settings">Settings</a></header>
    @if (data(); as d) {
      <div class="grid">
        <div class="card"><b class="ok">{{ d.present }}</b><span class="mu">Present</span></div>
        <div class="card"><b class="no">{{ d.absent }}</b><span class="mu">Absent</span></div>
        <div class="card"><b class="wa">{{ d.late }}</b><span class="mu">Late</span></div>
      </div>
      <div class="card row"><span>Salary to pay this month</span><span>{{ money(d.toPay) }}</span></div>
      <div class="card row"><span>Advances outstanding</span><span>{{ money(d.advances) }}</span></div>
      @if (d.pending.length) {
        <h2>Check-ins to approve</h2>
        @for (p of d.pending; track p.id) {
          <div class="card row">@if (p.selfie) { <img [src]="'/api/attendance/' + p.date + '/' + p.id + '/selfie'" [alt]="'Selfie of ' + p.name" style="width:64px;height:64px;object-fit:cover;border-radius:8px"> }
            <span style="flex:1">{{ p.name }}<br><span class="mu">{{ p.note }}</span></span>
            <span><button class="small" (click)="decide(p.id, 'approve')">Approve</button> <button class="small" (click)="decide(p.id, 'reject')">Reject</button></span></div>
        }
      }
      <h2>Staff</h2>
      @for (s of d.staff; track s.id) {
        @if (s.active || showLeft) {
        <div class="card row"><span>{{ s.name }}<br><span class="mu">{{ s.job }} · {{ money(s.rate) }} {{ s.type }}</span></span>
          <span>@if (!s.active) { <span class="mu">Left</span> } <a class="btn small" [routerLink]="['/staff', s.id]">Open</a></span></div>
        }
      }
      <button class="small" type="button" (click)="showLeft = !showLeft">{{ showLeft ? 'Hide' : 'Show' }} people who left</button>
      <h2>Add staff</h2>
      <form class="card" #f="ngForm" (ngSubmit)="add(f)">
        <employee-fields />
        <label>Salary type</label><select name="type" ngModel="monthly"><option value="monthly">Monthly</option><option value="daily">Daily</option><option value="hourly">Hourly</option></select>
        <label>Salary, daily wage or hourly rate (₹)</label><input name="rate" type="number" min="1" ngModel required>
        <button class="pri" [disabled]="f.invalid">Add staff</button>
      </form>
    }`,
})
export class Home {
  private api = inject(Api);
  money = money;
  showLeft = false;
  data = signal<Summary | null>(null);

  constructor() { this.load(); }

  async load() { this.data.set(await this.api.call<Summary>('GET', '/api/home')); }

  async add(form: NgForm) {
    const { type, rate, ...rest } = form.value;
    await this.api.call('POST', '/api/staff', { details: details(rest), pay: { type, rate } });
    form.resetForm({ type: 'monthly', shiftId: null });
    await this.load();
    this.api.toast('Staff added');
  }

  async decide(id: number, decision: string) {
    await this.api.call('POST', `/api/checkins/${id}/${decision}`, {});
    await this.load();
  }
}
