import { Component, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Api, PayType, Slip, Staff, money, today } from './api';
import { EmployeeFields, details } from './details';

interface Pay { type: PayType; rate: number }
interface Revision extends Pay { id: number; month: string; reason: string }
interface Profile { staff: Staff; net: Slip; username: string | null; consentAt: string | null; manager: boolean; starting: Pay; revisions: Revision[] }

@Component({
  imports: [FormsModule, RouterLink, EmployeeFields],
  template: `
    @if (profile(); as p) {
      <header><h1>{{ p.staff.name }}</h1><a class="btn small" routerLink="/home">Back</a></header>
      <div class="card">{{ p.staff.job }}<br><span class="mu">{{ money(p.staff.rate) }} {{ p.staff.type }}</span>
        @if (!p.staff.active) { <br><span class="wa">Left on {{ p.staff.exitDate }}</span> }
        <br><span class="mu">{{ p.consentAt ? 'Agreed to selfie and location on ' + p.consentAt : 'Has not agreed to selfie and location yet' }}</span></div>
      <h2>Details</h2>
      <form class="card" #e="ngForm" (ngSubmit)="edit(e.value)">
        <employee-fields [staff]="p.staff" />
        <button class="pri" [disabled]="e.invalid">Save details</button>
      </form>
      <div class="card">
        <div class="row"><span>This month net</span><span>{{ money(p.net.net) }}</span></div>
        <div class="row"><span>Advance balance</span><span>{{ money(p.staff.advance) }}</span></div>
        <div class="row"><span>Recovery per month</span><span>{{ money(p.staff.installment) }}</span></div>
      </div>
      <h2>Salary changes</h2>
      @for (r of p.revisions; track r.id) {
        <div class="card row"><span>From {{ r.month }}: {{ money(r.rate) }} {{ r.type }}<br><span class="mu">{{ r.reason }}</span></span>
          <button class="small" (click)="removeRevision(r)">Remove</button></div>
      }
      <div class="card mu">Starting salary: {{ money(p.starting.rate) }} {{ p.starting.type }}</div>
      @if (p.staff.active) {
      <form class="card" #c="ngForm" (ngSubmit)="revise(c)">
        <label>From month</label><input name="month" type="month" [ngModel]="thisMonth" required>
        <label>Salary type</label><select name="type" [ngModel]="p.staff.type"><option value="monthly">Monthly</option><option value="daily">Daily</option><option value="hourly">Hourly</option></select>
        <label>New salary, daily wage or hourly rate (₹)</label><input name="rate" type="number" min="1" ngModel required>
        <label>Reason</label><input name="reason" ngModel required maxlength="200">
        <button class="pri" [disabled]="c.invalid">Change salary</button>
      </form>
      <h2>PF, ESI and bank</h2>
      <form class="card" #b="ngForm" (ngSubmit)="savePayroll(b.value)">
        <label>Provident fund (PF)</label><select name="pf" [ngModel]="p.staff.pf"><option [ngValue]="false">Not deducted</option><option [ngValue]="true">Deducted from salary</option></select>
        <label>ESI</label><select name="esi" [ngModel]="p.staff.esi"><option [ngValue]="false">Not deducted</option><option [ngValue]="true">Deducted from salary</option></select>
        <label>UAN (PF number)</label><input name="uan" inputmode="numeric" [ngModel]="p.staff.uan" pattern="[0-9]{0,12}">
        <label>ESI number</label><input name="esiNumber" inputmode="numeric" [ngModel]="p.staff.esiNumber" pattern="[0-9]{0,17}">
        <label>Bank account number</label><input name="bankAccount" inputmode="numeric" autocomplete="off" [ngModel]="p.staff.bankAccount" pattern="[0-9]{0,18}">
        <label>IFSC</label><input name="ifsc" autocomplete="off" [ngModel]="p.staff.ifsc" pattern="([A-Z]{4}0[A-Z0-9]{6})?" maxlength="11">
        <label>UPI ID</label><input name="upi" autocomplete="off" [ngModel]="p.staff.upi" maxlength="60">
        <button class="pri" [disabled]="b.invalid">Save PF, ESI and bank</button>
      </form>
      <h2>Give advance</h2>
      <form class="card" #a="ngForm" (ngSubmit)="advance(a.value); a.resetForm()">
        <label>Amount</label><input name="amount" type="number" min="1" ngModel required>
        <label>Recover per month</label><input name="installment" type="number" min="1" ngModel required>
        <button class="pri" [disabled]="a.invalid">Save advance</button>
      </form>
      <h2>Staff login</h2>
      <form class="card" (ngSubmit)="saveLogin()">
        <div class="mu">{{ p.username ? 'Current username: ' + p.username + '. Saving replaces it.' : 'No login yet.' }}</div>
        <label>Username</label><input name="username" [(ngModel)]="username" autocomplete="off" required>
        <label>Password</label><input name="password" type="password" [(ngModel)]="password" autocomplete="new-password" required>
        <button class="pri">Save login</button>
      </form>
      @if (p.username) {
        <div class="card">{{ p.manager ? 'Manager of their branch.' : 'Not a manager.' }}
          <span class="mu">A manager approves check-ins and leave and edits attendance for the others in the same branch, and cannot see salaries.</span>
          <button class="pri" (click)="setManager(!p.manager)">{{ p.manager ? 'Remove manager rights' : 'Make manager' }}</button></div>
      }
      <h2>Leaving</h2>
      <div class="card"><label for="exit">Last working day</label><input id="exit" type="date" [max]="max" [(ngModel)]="exitDate">
        <button class="pri" (click)="deactivate(p.staff)">Mark as left</button></div>
      } @else {
        <button class="pri" (click)="activate()">Bring back</button>
      }
    }`,
})
export class StaffProfile {
  private api = inject(Api);
  private id = inject(ActivatedRoute).snapshot.paramMap.get('id');
  money = money;
  max = today();
  thisMonth = today().slice(0, 7);
  exitDate = today();
  profile = signal<Profile | null>(null);
  username = '';
  password = '';

  constructor() { this.load(); }

  async load() { this.profile.set(await this.api.call<Profile>('GET', `/api/staff/${this.id}`)); }

  async revise(form: NgForm) {
    await this.api.call('POST', `/api/staff/${this.id}/salary`, form.value);
    form.controls['reason'].reset();
    form.controls['rate'].reset();
    await this.load();
    this.api.toast('Salary change saved');
  }

  async removeRevision(r: Revision) {
    if (!confirm(`Remove the salary change from ${r.month}?`)) return;
    await this.api.call('DELETE', `/api/staff/${this.id}/salary/${r.id}`);
    await this.load();
  }

  async advance(value: object) {
    await this.api.call('POST', `/api/staff/${this.id}/advances`, value);
    await this.load();
    this.api.toast('Advance saved');
  }

  async saveLogin() {
    await this.api.call('PUT', `/api/staff/${this.id}/login`, { username: this.username, password: this.password });
    this.username = this.password = '';
    await this.load();
    this.api.toast('Login saved');
  }

  async savePayroll(value: object) {
    await this.api.call('PUT', `/api/staff/${this.id}/payroll-details`, value);
    await this.load();
    this.api.toast('Saved');
  }

  async setManager(manager: boolean) {
    await this.api.call('PUT', `/api/staff/${this.id}/manager`, { manager });
    await this.load();
    this.api.toast(manager ? 'Manager rights given. They need to log in again.' : 'Manager rights removed');
  }

  async edit(value: Record<string, unknown>) {
    await this.api.call('PUT', `/api/staff/${this.id}`, details(value));
    await this.load();
    this.api.toast('Details saved');
  }

  async deactivate(s: Staff) {
    if (!confirm(`Mark ${s.name} as left? Their history is kept and their login is removed.`)) return;
    await this.api.call('POST', `/api/staff/${this.id}/deactivate`, { exitDate: this.exitDate || null });
    await this.load();
  }

  async activate() {
    await this.api.call('POST', `/api/staff/${this.id}/activate`, {});
    await this.load();
  }
}
