import { Component, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { Api } from './api';

interface Entry { at: string; username: string; action: string; subject: string; details: string }

@Component({
  imports: [DatePipe, RouterLink],
  template: `
    <header><h1>History</h1><a class="btn small" routerLink="/settings">Back</a></header>
    @for (e of entries(); track $index) {
      <details class="card"><summary><b>{{ e.action }}</b> · {{ e.subject }}<br><span class="mu">{{ e.at | date: 'd MMM, HH:mm' }} by {{ e.username }}</span></summary>
        <div class="mu" style="overflow-wrap:anywhere">{{ e.details }}</div></details>
    } @empty { <div class="card mu">Nothing recorded yet.</div> }`,
})
export class History {
  entries = signal<Entry[]>([]);

  constructor() { inject(Api).call<Entry[]>('GET', '/api/audit').then((e) => this.entries.set(e)); }
}
