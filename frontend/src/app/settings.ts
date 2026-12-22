import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, download, locate, today } from './api';
import { ChangePassword } from './password';
import { BranchSettings } from './branches';
import { ScheduleSettings } from './schedule';

interface Values { lateFine: number; radius: number; selfieDays: number; leaveDays: number;
  pfRate: number; pfCeiling: number; esiRate: number; esiEmployerRate: number; esiCeiling: number; ptAmount: number; ptAbove: number; shopLat: number | null }

@Component({
  imports: [FormsModule, RouterLink, ScheduleSettings, BranchSettings, ChangePassword],
  template: `
    <header><h1>Settings</h1><a class="btn small" routerLink="/home">Back</a></header>
    @if (values(); as v) {
      <form class="card" #f="ngForm" (ngSubmit)="save(f.value)">
        <label>Late fine per day (₹)</label><input name="lateFine" type="number" min="0" [ngModel]="v.lateFine" required>
        <label>Allowed check-in distance (metres)</label><input name="radius" type="number" min="10" [ngModel]="v.radius" required>
        <label>Delete check-in selfies after (days)</label><input name="selfieDays" type="number" min="1" max="3650" [ngModel]="v.selfieDays" required>
        <label>Paid leave days per year</label><input name="leaveDays" type="number" min="0" max="366" [ngModel]="v.leaveDays" required>
        <button class="pri" [disabled]="f.invalid">Save</button>
      </form>
      <div class="card">Shop location: {{ v.shopLat === null ? 'not set' : 'set' }}<br>
        <span class="mu">Set it while standing in the shop. Without it, check-ins need approval.</span>
        <button class="pri" (click)="setShop()">Use my current location</button></div>
      <h2>PF, ESI and professional tax</h2>
      <form class="card" #s="ngForm" (ngSubmit)="saveStatutory(s.value)">
        <div class="mu">PF and ESI are deducted only for staff marked for them on their own page. Rates and limits change and differ by state: confirm them with your accountant.</div>
        <label>PF rate (% of base pay)</label><input name="pfRate" type="number" min="0" max="100" step="0.01" [ngModel]="v.pfRate" required>
        <label>PF only on base pay up to (₹ a month)</label><input name="pfCeiling" type="number" min="0" [ngModel]="v.pfCeiling" required>
        <label>ESI rate, employee (% of gross pay)</label><input name="esiRate" type="number" min="0" max="100" step="0.01" [ngModel]="v.esiRate" required>
        <label>ESI rate, employer (%)</label><input name="esiEmployerRate" type="number" min="0" max="100" step="0.01" [ngModel]="v.esiEmployerRate" required>
        <label>ESI only when the month's gross pay is up to (₹)</label><input name="esiCeiling" type="number" min="0" [ngModel]="v.esiCeiling" required>
        <label>Professional tax a month (₹, 0 for none)</label><input name="ptAmount" type="number" min="0" [ngModel]="v.ptAmount" required>
        <label>Professional tax only when gross pay is above (₹)</label><input name="ptAbove" type="number" min="0" [ngModel]="v.ptAbove" required>
        <button class="pri" [disabled]="s.invalid">Save PF, ESI and tax</button>
      </form>
    }
    <branch-settings />
    <schedule-settings />
    <h2>Records</h2>
    <a class="card btn" routerLink="/history">History of changes</a>
    <h2>Password</h2>
    <change-password />
    <h2>Backup</h2>
    <div class="card"><span class="mu">The server keeps hourly and daily copies. Download one to keep on another device.</span>
      <button class="pri" (click)="backup()">Download backup</button>
      <label>Restore from a backup file</label><input type="file" accept=".json" (change)="restore($any($event.target))"></div>
    <button class="small" (click)="api.logout()">Log out</button>`,
})
export class Settings {
  api = inject(Api);
  values = signal<Values | null>(null);

  constructor() { this.load(); }

  async load() { this.values.set(await this.api.call<Values>('GET', '/api/settings')); }

  async save(value: object) {
    await this.api.call('PUT', '/api/settings', value);
    this.api.toast('Saved');
  }

  async saveStatutory(value: object) {
    await this.api.call('PUT', '/api/settings/statutory', value);
    await this.load();
    this.api.toast('Saved');
  }

  async setShop() {
    const here = await locate();
    if (!here) return this.api.toast('Location not available');
    await this.api.call('PUT', '/api/settings/shop', here);
    await this.load();
    this.api.toast('Shop location saved');
  }

  async backup() {
    download(`staffbook-backup-${today()}.json`, JSON.stringify(await this.api.call('GET', '/api/backup')), 'application/json');
  }

  async restore(input: HTMLInputElement) {
    const file = input.files?.[0];
    input.value = '';
    if (!file || !confirm('Replace all current data with this backup?')) return;
    let data: unknown;
    try { data = JSON.parse(await file.text()); } catch { return this.api.toast('Not a backup file'); }
    await this.api.call('POST', '/api/restore', data);
    await this.load();
    this.api.toast('Backup restored');
  }
}
