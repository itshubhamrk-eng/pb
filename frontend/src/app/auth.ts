import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { Api } from './api';
import { T, lang, toggleLang } from './i18n';

@Component({
  imports: [FormsModule, T],
  styles: `
    :host{display:flex;flex-direction:column;min-height:calc(100vh - 120px);justify-content:center}
    .lang{align-self:flex-end;margin-bottom:auto}
    .brand{text-align:center;margin:24px 0 20px}
    .brand svg{width:84px;height:84px;border-radius:24px;box-shadow:0 0 0 8px rgb(124 58 237 / .14),0 18px 44px rgb(190 40 160 / .45)}
    @keyframes float{50%{transform:translateY(-8px)}}
    @keyframes draw{to{stroke-dashoffset:0}}
    @keyframes land{from{opacity:0;transform:scale(.4) rotate(-20deg)}to{opacity:1;transform:none}}
    .brand svg{animation:land .6s cubic-bezier(.2,.9,.3,1.3) both,float 4s ease-in-out .6s infinite}
    .brand path{stroke-dasharray:48;stroke-dashoffset:48;animation:draw .5s ease-out .45s forwards}
    .brand h1{font-size:36px;letter-spacing:-1px;margin:18px 0 4px}
    .brand p{margin:0;color:var(--mu);font-size:16px}
    form{padding:22px 18px 20px;border-radius:22px;box-shadow:0 18px 50px rgb(49 36 130 / .22)}
    h2{font-size:18px;color:var(--fg);margin:0 0 6px;text-transform:none;letter-spacing:0}
    label{font-size:14px;margin-top:12px}
    input{padding:13px 14px;font-size:16px;border-radius:12px}
    .password{position:relative}
    .password input{padding-right:70px}
    .password button{position:absolute;right:6px;top:50%;transform:translateY(-50%);border:0;background:none;color:var(--pri);padding:6px 8px;font-size:14px}
    button.pri{padding:14px;font-size:17px;margin-top:20px;border-radius:14px}
    .help{text-align:center;margin:14px 8px auto}`,
  template: `
    <button class="small lang" type="button" (click)="toggleLang()">{{ lang() === 'hi' ? 'English' : 'हिन्दी' }}</button>
    <div class="brand">
      <svg viewBox="0 0 64 64" aria-hidden="true"><defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#4f46e5"/><stop offset=".55" stop-color="#7c3aed"/><stop offset="1" stop-color="#db2777"/></linearGradient></defs>
        <rect width="64" height="64" fill="url(#g)"/>
        <path d="M18 33.5l9.5 9.5L46 23" fill="none" stroke="#fff" stroke-width="6" stroke-linecap="round" stroke-linejoin="round"/></svg>
      <h1>StaffBook</h1>
      <p>{{ 'Attendance and salary for your team' | t }}</p>
    </div>
    <form class="card" (ngSubmit)="submit()">
      <h2>{{ (api.needsSetup() ? 'Create the owner account' : 'Log in to your account') | t }}</h2>
      <label for="u">{{ 'Username' | t }}</label>
      <input id="u" name="username" [(ngModel)]="username" autocomplete="username" autocapitalize="none" spellcheck="false"
        required minlength="3" maxlength="30" autofocus>
      <label for="p">{{ 'Password' | t }}</label>
      <div class="password">
        <input id="p" name="password" [type]="show() ? 'text' : 'password'" [(ngModel)]="password"
          [autocomplete]="api.needsSetup() ? 'new-password' : 'current-password'" required minlength="8">
        <button type="button" (click)="show.set(!show())" [attr.aria-pressed]="show()">{{ (show() ? 'Hide' : 'Show') | t }}</button>
      </div>
      <button class="pri" [disabled]="busy()">{{ (api.needsSetup() ? 'Create account' : 'Log in') | t }}</button>
    </form>
    <p class="mu help">
      @if (api.needsSetup()) {
        {{ 'First time here. This account runs the business: use 8 or more characters for the password. Staff get their own logins from you later.' | t }}
      } @else {
        {{ 'Forgot your password? Staff: ask the owner for a new one. Owner: reset it on the server computer.' | t }}
      }
    </p>`,
})
export class Login {
  api = inject(Api);
  private router = inject(Router);
  lang = lang;
  toggleLang = toggleLang;
  show = signal(false);
  busy = signal(false);
  username = '';
  password = '';

  async submit() {
    if (this.busy()) return;
    this.busy.set(true);
    try {
      const url = this.api.needsSetup() ? '/api/setup' : '/api/login';
      await this.api.call('POST', url, { username: this.username, password: this.password });
      const session = await this.api.session();
      await this.router.navigateByUrl(session.user?.role === 'staff' ? '/me' : '/home');
    } finally {
      this.busy.set(false);
    }
  }
}
