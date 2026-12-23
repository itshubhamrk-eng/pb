import { Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, Staff, money } from './api';
import { Approvals } from './approvals';
import { EmployeeFields, details } from './details';

interface Summary {
  present: number; absent: number; late: number; leave: number; expected: number; toPay: number; advances: number;
  inNow: { id: number; name: string; since: string }[];
  week: { date: string; present: number }[];
  staff: Staff[];
}

// Circumference of the ring (radius 52). The same number is in the fill keyframes below.
const RING = 326.7;
// Fixed set, all dark enough for white letters.
const HUES = [245, 268, 292, 326, 205, 172, 14];

@Component({
  imports: [FormsModule, RouterLink, EmployeeFields, Approvals],
  host: { '(window:focus)': 'load()' },
  styles: `
    @keyframes fill{from{stroke-dashoffset:326.7}}
    @keyframes grow{from{transform:scaleY(0)}}
    @keyframes pulse{0%{box-shadow:0 0 0 0 rgb(34 197 94 / .6)}100%{box-shadow:0 0 0 9px rgb(34 197 94 / 0)}}
    .hello{margin:0 2px 14px}
    .hello .mu{font-size:14px}
    .today{display:flex;gap:16px;align-items:center}
    .ring{position:relative;width:124px;height:124px;flex:none}
    .ring svg{width:124px;height:124px;transform:rotate(-90deg)}
    .ring circle{fill:none;stroke-width:11}
    .ring .track{stroke:var(--tint)}
    .ring .value{stroke:url(#ring);stroke-linecap:round;animation:fill 1.1s cubic-bezier(.2,.8,.2,1) .15s backwards;transition:stroke-dashoffset .6s ease}
    .ring div{position:absolute;inset:0;display:flex;flex-direction:column;align-items:center;justify-content:center;line-height:1.15}
    .ring b{font-size:26px}
    .week{flex:1;min-width:0}
    .bars{display:flex;gap:6px;align-items:flex-end;height:78px;margin-top:6px}
    .bars div{flex:1;display:flex;flex-direction:column;justify-content:flex-end;align-items:center;height:100%;font-size:11px;color:var(--mu)}
    .bars i{display:block;width:100%;min-height:3px;border-radius:4px 4px 2px 2px;background:var(--tint);transform-origin:bottom;animation:grow .7s cubic-bezier(.2,.8,.2,1) backwards}
    .bars .has i{background:var(--b2)}
    .bars .now i{background:linear-gradient(180deg,var(--b3),var(--b2))}
    .bars .now{color:var(--fg);font-weight:700}
    .days{display:flex;gap:6px;font-size:11px;color:var(--mu);margin-top:3px}
    .days span{flex:1;text-align:center}
    .days .now{color:var(--fg);font-weight:700}
    .live{display:inline-block;width:9px;height:9px;border-radius:50%;background:#22c55e;margin-right:8px;animation:pulse 1.6s ease-out infinite}
    .chips{display:flex;flex-wrap:wrap;gap:8px;margin-top:10px}
    .chips a{display:flex;align-items:center;gap:8px;padding:4px 12px 4px 4px;border-radius:999px;background:var(--tint);color:var(--fg);text-decoration:none;font-size:13px}
    .face{display:inline-flex;align-items:center;justify-content:center;width:38px;height:38px;border-radius:50%;color:#fff;font-weight:700;font-size:14px;flex:none}
    .chips .face{width:28px;height:28px;font-size:11px}
    .who{display:flex;align-items:center;gap:12px;min-width:0}
    @media(prefers-reduced-motion:reduce){.ring .value,.bars i,.live{animation:none}}`,
  template: `
    <header><h1>{{ greeting }}</h1><a class="btn small" routerLink="/settings">Settings</a></header>
    @if (data(); as d) {
      <div class="hello mu">{{ dateLine }}</div>
      <div class="card today">
        <div class="ring" role="img" [attr.aria-label]="d.present + ' of ' + d.expected + ' staff present today'">
          <svg viewBox="0 0 124 124"><defs><linearGradient id="ring" x1="0" y1="0" x2="1" y2="1">
            <stop offset="0" stop-color="#6366f1"/><stop offset=".6" stop-color="#a855f7"/><stop offset="1" stop-color="#ec4899"/></linearGradient></defs>
            <circle class="track" cx="62" cy="62" r="52"/>
            <circle class="value" cx="62" cy="62" r="52" [attr.stroke-dasharray]="ring" [attr.stroke-dashoffset]="offset()"/></svg>
          <div><b>{{ d.present }}/{{ d.expected }}</b><span class="mu">present</span></div>
        </div>
        <div class="week">
          <b>Last 7 days</b><div class="mu">People who worked each day</div>
          <div class="bars">
            @for (w of d.week; track w.date; let last = $last; let i = $index) {
              <div [class.now]="last" [class.has]="w.present > 0" [title]="w.date + ': ' + w.present + ' worked'">{{ w.present }}
                <i [style.height.%]="bar(w.present)" [style.animation-delay.ms]="200 + i * 60"></i></div>
            }
          </div>
          <div class="days">@for (w of d.week; track w.date; let last = $last) { <span [class.now]="last">{{ day(w.date) }}</span> }</div>
        </div>
      </div>
      <div class="grid">
        <div class="card"><b>{{ d.present }}</b><span class="mu">Present</span></div>
        <div class="card"><b>{{ d.absent }}</b><span class="mu">Absent</span></div>
        <div class="card"><b>{{ d.late }}</b><span class="mu">Late</span></div>
      </div>
      @if (unmarked(); as n) {
        <a class="card row" routerLink="/attendance" style="text-decoration:none;color:inherit"><span>{{ n }} not marked yet today</span><span class="btn small">Mark now</span></a>
      }
      <div class="card">
        <div class="row"><b><span class="live"></span>At work right now</b><span class="mu">{{ d.inNow.length }}</span></div>
        @if (d.inNow.length) {
          <div class="chips">@for (p of d.inNow; track p.id) {
            <a [routerLink]="['/staff', p.id]"><span class="face" [style.background]="tone(p.name)">{{ initials(p.name) }}</span>{{ p.name }} · {{ p.since }}</a>
          }</div>
        } @else { <div class="mu" style="margin-top:6px">Nobody is checked in right now.</div> }
      </div>
      <div class="card row hero"><span>Salary to pay this month</span><span>{{ money(toPay()) }}</span></div>
      <div class="card row"><span>Advances outstanding</span><span>{{ money(d.advances) }}</span></div>
      <approvals (changed)="load()" />
      <h2>Staff</h2>
      @for (s of d.staff; track s.id) {
        @if (s.active || showLeft) {
        <div class="card row"><span class="who"><span class="face" [style.background]="tone(s.name)">{{ initials(s.name) }}</span>
            <span>{{ s.name }}<br><span class="mu">{{ s.job }} · {{ money(s.rate) }} {{ s.type }}</span></span></span>
          <span>@if (!s.active) { <span class="mu">Left</span>&ngsp; } <a class="btn small" [routerLink]="['/staff', s.id]">Open</a></span></div>
        }
      }
      <button class="small" type="button" (click)="showLeft = !showLeft">{{ showLeft ? 'Hide' : 'Show' }} people who left</button>
      <h2>Add staff</h2>
      <form class="card" #f="ngForm" (ngSubmit)="add(f)">
        <employee-fields />
        <label>Salary type</label><select name="type" ngModel="monthly"><option value="monthly">Monthly</option><option value="daily">Daily</option><option value="hourly">Hourly</option></select>
        <label>Salary, daily wage or hourly rate (₹)</label><input name="rate" type="number" min="1" ngModel required>
        <button class="pri" [disabled]="f.invalid">Add staff</button>
      </form>
    }`,
})
export class Home {
  private api = inject(Api);
  money = money;
  showLeft = false;
  ring = RING;
  data = signal<Summary | null>(null);
  /** The salary figure as shown: it counts up to the real value. */
  toPay = signal(0);
  offset = computed(() => {
    const d = this.data();
    return RING * (1 - (d && d.expected ? Math.min(1, d.present / d.expected) : 0));
  });
  unmarked = computed(() => {
    const d = this.data();
    return d ? Math.max(0, d.expected - d.present - d.absent - d.leave) : 0;
  });
  private top = computed(() => Math.max(1, this.data()?.expected ?? 0, ...(this.data()?.week ?? []).map((w) => w.present)));
  greeting = ((h) => (h < 12 ? 'Good morning' : h < 17 ? 'Good afternoon' : 'Good evening'))(new Date().getHours());
  dateLine = new Date().toLocaleDateString('en-IN', { weekday: 'long', day: 'numeric', month: 'long' });

  constructor() {
    this.load();
    // Keeps the live parts fresh while the screen stays open.
    const timer = setInterval(() => { if (!document.hidden) this.load(); }, 30000);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  async load() {
    const d = await this.api.call<Summary>('GET', '/api/home');
    this.data.set(d);
    this.count(d.toPay);
  }

  bar(n: number) { return (n / this.top()) * 100; }
  day(date: string) { return new Date(date + 'T00:00').toLocaleDateString('en-IN', { weekday: 'narrow' }); }
  initials(name: string) { return name.trim().split(/\s+/).slice(0, 2).map((w) => w[0]).join('').toUpperCase(); }
  tone(name: string) {
    let sum = 0;
    for (const c of name) sum += c.codePointAt(0)!;
    return `hsl(${HUES[sum % HUES.length]} 62% 44%)`;
  }

  private count(target: number) {
    const from = this.toPay();
    if (from === target) return;
    if (matchMedia('(prefers-reduced-motion: reduce)').matches) { this.toPay.set(target); return; }
    const start = performance.now();
    const step = (now: number) => {
      const t = Math.min(1, (now - start) / 900);
      this.toPay.set(Math.round(from + (target - from) * (1 - Math.pow(1 - t, 3))));
      if (t < 1) requestAnimationFrame(step);
    };
    requestAnimationFrame(step);
  }

  async add(form: NgForm) {
    const { type, rate, ...rest } = form.value;
    await this.api.call('POST', '/api/staff', { details: details(rest), pay: { type, rate } });
    form.resetForm({ type: 'monthly', shiftId: null, branchId: null });
    await this.load();
    this.api.toast('Staff added');
  }
}
