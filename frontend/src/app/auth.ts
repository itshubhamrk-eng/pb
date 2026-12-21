import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { Api } from './api';

@Component({
  imports: [FormsModule],
  template: `
    <header><h1>{{ api.needsSetup() ? 'Create owner account' : 'StaffBook' }}</h1></header>
    <form class="card" (ngSubmit)="submit()">
      <label for="u">Username</label><input id="u" name="username" [(ngModel)]="username" autocomplete="username" required minlength="3" maxlength="30">
      <label for="p">Password</label><input id="p" name="password" type="password" [(ngModel)]="password"
        [autocomplete]="api.needsSetup() ? 'new-password' : 'current-password'" required minlength="8">
      <button class="pri">{{ api.needsSetup() ? 'Create account' : 'Log in' }}</button>
    </form>
    @if (api.needsSetup()) { <div class="card mu">Password needs 8 or more characters. There is no reset yet, so keep it safe.</div> }`,
})
export class Login {
  api = inject(Api);
  private router = inject(Router);
  username = '';
  password = '';

  async submit() {
    const url = this.api.needsSetup() ? '/api/setup' : '/api/login';
    await this.api.call('POST', url, { username: this.username, password: this.password });
    const session = await this.api.session();
    await this.router.navigateByUrl(session.user?.role === 'staff' ? '/me' : '/home');
  }
}
