import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, Slip, Staff, money } from './api';

interface Profile { staff: Staff; net: Slip; username: string | null }

@Component({
  imports: [FormsModule, RouterLink],
  template: `
    @if (profile(); as p) {
      <header><h1>{{ p.staff.name }}</h1><a class="btn small" routerLink="/home">Back</a></header>
      <div class="card">{{ p.staff.job }}<br><span class="mu">{{ money(p.staff.rate) }} {{ p.staff.type }}</span></div>
      <div class="card">
        <div class="row"><span>This month net</span><span>{{ money(p.net.net) }}</span></div>
        <div class="row"><span>Advance balance</span><span>{{ money(p.staff.advance) }}</span></div>
        <div class="row"><span>Recovery per month</span><span>{{ money(p.staff.installment) }}</span></div>
      </div>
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
      <button class="small no" (click)="remove(p.staff)">Remove staff</button>
    }`,
})
export class StaffProfile {
  private api = inject(Api);
  private router = inject(Router);
  private id = inject(ActivatedRoute).snapshot.paramMap.get('id');
  money = money;
  profile = signal<Profile | null>(null);
  username = '';
  password = '';

  constructor() { this.load(); }

  async load() { this.profile.set(await this.api.call<Profile>('GET', `/api/staff/${this.id}`)); }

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

  async remove(s: Staff) {
    if (!confirm(`Remove ${s.name}? Their attendance, payslips and login are deleted.`)) return;
    await this.api.call('DELETE', `/api/staff/${s.id}`);
    await this.router.navigateByUrl('/home');
  }
}
