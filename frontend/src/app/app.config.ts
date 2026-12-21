import { provideHttpClient } from '@angular/common/http';
import { ApplicationConfig, inject, provideBrowserGlobalErrorListeners } from '@angular/core';
import { CanActivateFn, Router, Routes, provideRouter, withHashLocation } from '@angular/router';
import { Api } from './api';
import { Attendance } from './attendance';
import { Login } from './auth';
import { History } from './history';
import { Home } from './home';
import { MyPage } from './me';
import { Pay } from './pay';
import { Settings } from './settings';
import { StaffProfile } from './staff';

// The server enforces access; these guards only send people to the right screen.
const only = (role: 'owner' | 'staff'): CanActivateFn => async () => {
  const api = inject(Api);
  const router = inject(Router);
  const { user } = await api.session();
  if (!user) return router.parseUrl('/login');
  return user.role === role || router.parseUrl(user.role === 'owner' ? '/home' : '/me');
};

const guest: CanActivateFn = async () => {
  const api = inject(Api);
  const router = inject(Router);
  const { user } = await api.session();
  return !user || router.parseUrl(user.role === 'owner' ? '/home' : '/me');
};

const owner = [only('owner')];

const routes: Routes = [
  { path: 'login', component: Login, canActivate: [guest] },
  { path: 'home', component: Home, canActivate: owner },
  { path: 'staff/:id', component: StaffProfile, canActivate: owner },
  { path: 'attendance', component: Attendance, canActivate: owner },
  { path: 'salary', component: Pay, canActivate: owner },
  { path: 'reports', component: Pay, canActivate: owner, data: { report: true } },
  { path: 'settings', component: Settings, canActivate: owner },
  { path: 'history', component: History, canActivate: owner },
  { path: 'me', component: MyPage, canActivate: [only('staff')] },
  { path: '**', redirectTo: 'login' },
];

export const appConfig: ApplicationConfig = {
  providers: [provideBrowserGlobalErrorListeners(), provideHttpClient(), provideRouter(routes, withHashLocation())],
};
