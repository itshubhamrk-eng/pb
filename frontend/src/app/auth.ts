import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { Api } from './api';
import { T, lang, toggleLang } from './i18n';

@Component({
  imports: [FormsModule, T],
  template: `
    <header><h1>{{ api.needsSetup() ? 'Create owner account' : 'StaffBook' }}</h1>
      <button class="small" type="button" (click)="toggleLang()">{{ lang() === 'hi' ? 'English' : 'हिन्दी' }}</button></header>
    <form class="card" (ngSubmit)="submit()">
      <label for="u">{{ 'Username' | t }}</label><input id="u" name="username" [(ngModel)]="username" autocomplete="username" required minlength="3" maxlength="30">
      <label for="p">{{ 'Password' | t }}</label><input id="p" name="password" type="password" [(ngModel)]="password"
        [autocomplete]="api.needsSetup() ? 'new-password' : 'current-password'" required minlength="8">
      <button class="pri">{{ api.needsSetup() ? 'Create account' : ('Log in' | t) }}</button>
    </form>
    @if (api.needsSetup()) { <div class="card mu">Password needs 8 or more characters. If you forget it, reset it on the server computer with "./run.sh owner-password".</div> }`,
})
export class Login {
  api = inject(Api);
  private router = inject(Router);
  lang = lang;
  toggleLang = toggleLang;
  username = '';
  password = '';

  async submit() {
    const url = this.api.needsSetup() ? '/api/setup' : '/api/login';
    await this.api.call('POST', url, { username: this.username, password: this.password });
    const session = await this.api.session();
    await this.router.navigateByUrl(session.user?.role === 'staff' ? '/me' : '/home');
  }
}
