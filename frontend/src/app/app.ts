import { Component, inject } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Api } from './api';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  template: `
    <main><router-outlet /></main>
    @if (api.user()?.role === 'owner') {
      <nav>
        <a routerLink="/home" routerLinkActive="on">Home</a>
        <a routerLink="/attendance" routerLinkActive="on">Attendance</a>
        <a routerLink="/salary" routerLinkActive="on">Salary</a>
        <a routerLink="/reports" routerLinkActive="on">Reports</a>
      </nav>
    }
    @if (api.message()) { <div class="toast" role="status">{{ api.message() }}</div> }`,
})
export class App {
  api = inject(Api);
}
