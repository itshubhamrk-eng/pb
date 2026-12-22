import { Component, inject } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Api } from './api';
import { T } from './i18n';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, T],
  template: `
    <main><router-outlet /></main>
    @if (api.user(); as user) {
      @if (user.role === 'owner') {
        <nav>
          <a routerLink="/home" routerLinkActive="on">Home</a>
          <a routerLink="/attendance" routerLinkActive="on">Attendance</a>
          <a routerLink="/salary" routerLinkActive="on">Salary</a>
          <a routerLink="/reports" routerLinkActive="on">Reports</a>
        </nav>
      } @else if (user.manager) {
        <nav>
          <a routerLink="/me" routerLinkActive="on">{{ 'Me' | t }}</a>
          <a routerLink="/attendance" routerLinkActive="on">{{ 'Team' | t }}</a>
        </nav>
      }
    }
    @if (api.message()) { <div class="toast" role="status">{{ api.message() }}</div> }`,
})
export class App {
  api = inject(Api);
}
