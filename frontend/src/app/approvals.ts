import { Component, inject, output, signal } from '@angular/core';
import { Api } from './api';

interface Waiting {
  checkins: { id: number; name: string; note: string; date: string; selfie: boolean }[];
  leave: { id: number; name: string; fromDate: string; toDate: string; reason: string; used: number; allowance: number }[];
}

/** Check-ins and leave requests waiting for a decision, for the owner and for managers. */
@Component({
  selector: 'approvals',
  host: { '(window:focus)': 'load()' },
  template: `
    @if (data(); as d) {
      @if (d.checkins.length) {
        <h2>Check-ins to approve</h2>
        @for (p of d.checkins; track p.id) {
          <div class="card row">@if (p.selfie) { <img [src]="'/api/attendance/' + p.date + '/' + p.id + '/selfie'" [alt]="'Selfie of ' + p.name" style="width:64px;height:64px;object-fit:cover;border-radius:8px"> }
            <span style="flex:1">{{ p.name }}<br><span class="mu">{{ p.note }}</span></span>
            <span><button class="small" (click)="decide('checkins', p.id, 'approve')">Approve</button> <button class="small" (click)="decide('checkins', p.id, 'reject')">Reject</button></span></div>
        }
      }
      @if (d.leave.length) {
        <h2>Leave to approve</h2>
        @for (l of d.leave; track l.id) {
          <div class="card row"><span>{{ l.name }}: {{ l.fromDate }} to {{ l.toDate }}<br>
            <span class="mu">{{ l.reason }} · {{ l.used }} of {{ l.allowance }} paid leave days used this year</span></span>
            <span><button class="small" (click)="decide('leave', l.id, 'approve')">Approve leave</button> <button class="small" (click)="decide('leave', l.id, 'reject')">Reject leave</button></span></div>
        }
      }
    }`,
})
export class Approvals {
  private api = inject(Api);
  changed = output<void>();
  data = signal<Waiting | null>(null);

  constructor() { this.load(); }

  async load() { this.data.set(await this.api.call<Waiting>('GET', '/api/approvals')); }

  async decide(kind: 'checkins' | 'leave', id: number, decision: string) {
    try {
      await this.api.call('POST', `/api/${kind}/${id}/${decision}`, {});
    } finally {
      await this.load();
    }
    this.changed.emit();
  }
}
