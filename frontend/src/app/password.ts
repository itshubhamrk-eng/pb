import { Component, inject } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { Api } from './api';
import { T, t } from './i18n';

@Component({
  selector: 'change-password',
  imports: [FormsModule, T],
  template: `
    <form class="card" #f="ngForm" (ngSubmit)="save(f)">
      <label>{{ 'Current password' | t }}</label><input name="current" type="password" ngModel required autocomplete="current-password">
      <label>{{ 'New password' | t }}</label><input name="next" type="password" ngModel required minlength="8" autocomplete="new-password">
      <button class="pri" [disabled]="f.invalid">{{ 'Change password' | t }}</button>
    </form>`,
})
export class ChangePassword {
  private api = inject(Api);

  async save(form: NgForm) {
    await this.api.call('POST', '/api/password', form.value);
    form.resetForm();
    this.api.toast(t('Password changed'));
  }
}
