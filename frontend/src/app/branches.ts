import { Component, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { Api, Branch, locate } from './api';

/** Branches, shown on the settings screen. */
@Component({
  selector: 'branch-settings',
  imports: [FormsModule],
  template: `
    <h2>Branches</h2>
    @for (b of branches(); track b.id) {
      <div class="card row"><span>{{ b.name }}<br><span class="mu">{{ b.lat === null ? 'No location: check-ins use the shop location' : 'Location set' }}</span></span>
        <span><button class="small" (click)="setLocation(b)">Set location here</button> <button class="small" (click)="remove(b)">Remove</button></span></div>
    }
    <form class="card" #f="ngForm" (ngSubmit)="add(f)">
      <label>Branch name</label><input name="name" ngModel required maxlength="40">
      <button class="pri" [disabled]="f.invalid">Add branch</button>
    </form>`,
})
export class BranchSettings {
  private api = inject(Api);
  branches = signal<Branch[]>([]);

  constructor() { this.load(); }

  async load() { this.branches.set(await this.api.call<Branch[]>('GET', '/api/branches')); }

  async add(form: NgForm) {
    await this.api.call('POST', '/api/branches', form.value);
    form.resetForm();
    await this.load();
  }

  async setLocation(b: Branch) {
    const here = await locate();
    if (!here) return this.api.toast('Location not available');
    await this.api.call('PUT', `/api/branches/${b.id}/location`, here);
    await this.load();
    this.api.toast('Branch location saved');
  }

  async remove(b: Branch) {
    if (!confirm(`Remove the branch ${b.name}?`)) return;
    await this.api.call('DELETE', `/api/branches/${b.id}`);
    await this.load();
  }
}
