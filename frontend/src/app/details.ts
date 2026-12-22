import { Component, inject, input, signal } from '@angular/core';
import { ControlContainer, FormsModule, NgForm } from '@angular/forms';
import { Api, Branch, Shift, Staff } from './api';

/** Employee fields shared by the add and edit forms. Belongs inside a <form>. */
@Component({
  selector: 'employee-fields',
  imports: [FormsModule],
  viewProviders: [{ provide: ControlContainer, useExisting: NgForm }],
  template: `
    <label>Name</label><input name="name" [ngModel]="staff()?.name" required maxlength="40">
    <label>Job</label><input name="job" [ngModel]="staff()?.job" required maxlength="30">
    <label>Phone</label><input name="phone" type="tel" [ngModel]="staff()?.phone" pattern="[0-9+ \\-]{0,20}">
    <label>Address</label><input name="address" [ngModel]="staff()?.address" maxlength="200">
    <label>Joining date</label><input name="joiningDate" type="date" [ngModel]="staff()?.joiningDate">
    <label>Shift</label><select name="shiftId" [ngModel]="staff()?.shiftId ?? null">
      <option [ngValue]="null">No shift (no late marking)</option>
      @for (s of shifts(); track s.id) { <option [ngValue]="s.id">{{ s.name }} {{ s.start }}–{{ s.end }}</option> }
    </select>
    @if (branches().length) {
      <label>Branch</label><select name="branchId" [ngModel]="staff()?.branchId ?? null">
        <option [ngValue]="null">No branch</option>
        @for (b of branches(); track b.id) { <option [ngValue]="b.id">{{ b.name }}</option> }
      </select>
    }
    <label>Emergency contact name</label><input name="emergencyName" [ngModel]="staff()?.emergencyName" maxlength="40">
    <label>Emergency contact phone</label><input name="emergencyPhone" type="tel" [ngModel]="staff()?.emergencyPhone" pattern="[0-9+ \\-]{0,20}">`,
})
export class EmployeeFields {
  staff = input<Staff | null>(null);
  shifts = signal<Shift[]>([]);

  branches = signal<Branch[]>([]);

  constructor() {
    const api = inject(Api);
    api.call<Shift[]>('GET', '/api/shifts').then((s) => this.shifts.set(s));
    api.call<Branch[]>('GET', '/api/branches').then((b) => this.branches.set(b));
  }
}

/** Empty date and text inputs are sent as null or "". */
export const details = (v: Record<string, unknown>) => ({ ...v, joiningDate: v['joiningDate'] || null });
