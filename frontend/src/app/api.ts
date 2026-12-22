import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';

export interface User { username: string; role: 'owner' | 'staff'; manager: boolean }
export interface Branch { id: number; name: string; lat: number | null }
export type PayType = 'monthly' | 'daily' | 'hourly';
export interface Staff { id: number; name: string; job: string; type: PayType; rate: number; advance: number; installment: number;
  phone: string; address: string; joiningDate: string | null; exitDate: string | null;
  emergencyName: string; emergencyPhone: string; active: boolean; shiftId: number | null; branchId: number | null;
  pf: boolean; esi: boolean; uan: string; esiNumber: string; bankAccount: string; ifsc: string; upi: string }
export interface Shift { id: number; name: string; start: string; end: string; graceMinutes: number; weeklyOff: number | null }
export interface Days { present: number; late: number; half: number; absent: number; leave: number; otHours: number }
export interface Slip { base: number; overtime: number; bonus: number; fine: number; deduction: number; advance: number; net: number; days: Days; workedMinutes: number;
  pf: number; esi: number; pt: number; employerPf: number; employerEsi: number }
export interface Adjustment { id: number; kind: 'BONUS' | 'DEDUCTION'; amount: number; reason: string }
export interface PayRow { id: number; name: string; type: PayType; rate: number; status: 'DRAFT' | 'FINALISED' | 'PAID'; paidOn: string | null; active: boolean; advanceDue: number; slip: Slip; adjustments: Adjustment[];
  ids: { uan: string; esiNumber: string; bankAccount: string; ifsc: string; upi: string } }
export interface Mark { status?: string; otHours?: number; checkIn?: string; checkOut?: string; workedMinutes?: number; requestedAt?: string; pending?: string; note?: string }

/** Shrinks a photo to at most 640px and returns it as base64 JPEG. Rejects when the file is not an image. */
export async function photo(file: File): Promise<string> {
  const image = await createImageBitmap(file);
  const scale = Math.min(1, 640 / Math.max(image.width, image.height));
  const canvas = document.createElement('canvas');
  canvas.width = Math.round(image.width * scale);
  canvas.height = Math.round(image.height * scale);
  canvas.getContext('2d')!.drawImage(image, 0, 0, canvas.width, canvas.height);
  return canvas.toDataURL('image/jpeg', 0.7).split(',')[1];
}
export const hours = (m: number) => `${Math.floor(m / 60)}h ${m % 60}m`;

export const NAMES: Record<string, string> = { P: 'Present', L: 'Late', H: 'Half', A: 'Absent', V: 'Leave' };
const pad = (n: number) => String(n).padStart(2, '0');
export const today = () => { const d = new Date(); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`; };
export const money = (n: number) => '₹' + Math.round(n).toLocaleString('en-IN');

export function download(name: string, text: BlobPart, type: string) {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([text], { type }));
  a.download = name;
  a.click();
  URL.revokeObjectURL(a.href);
}

export const locate = () => new Promise<{ lat: number; lng: number } | null>((resolve) => {
  if (!navigator.geolocation) return resolve(null);
  navigator.geolocation.getCurrentPosition(
    (p) => resolve({ lat: p.coords.latitude, lng: p.coords.longitude }), () => resolve(null), { timeout: 8000 });
});

@Injectable({ providedIn: 'root' })
export class Api {
  private http = inject(HttpClient);
  private router = inject(Router);
  private timer?: ReturnType<typeof setTimeout>;

  readonly user = signal<User | null>(null);
  readonly needsSetup = signal(false);
  readonly message = signal('');

  toast(text: string) {
    this.message.set(text);
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.message.set(''), 2500);
  }

  async session() {
    const s = await this.call<{ setup: boolean; user: User | null }>('GET', '/api/session');
    this.user.set(s.user);
    this.needsSetup.set(s.setup);
    return s;
  }

  /** Shows the server's message on failure, then rethrows so the caller stops. */
  async call<T>(method: string, url: string, body?: unknown): Promise<T> {
    try {
      return await firstValueFrom(this.http.request<T>(method, url, { body }));
    } catch (error) {
      const e = error as HttpErrorResponse;
      if (e.status === 401 && url !== '/api/login') {
        this.user.set(null);
        await this.router.navigateByUrl('/login');
      }
      this.toast(e.status === 0 ? 'Cannot reach the server' : e.error?.message || 'Request failed');
      throw error;
    }
  }

  /** Downloads a file the server makes, such as a payslip PDF. */
  async file(url: string, name: string) {
    const res = await fetch(url).catch(() => null);
    if (!res?.ok) return this.toast((await res?.json().catch(() => null))?.message || 'Download failed');
    download(name, await res.blob(), 'application/pdf');
  }

  async logout() {
    await this.call('POST', '/api/logout', {});
    await this.session();
    await this.router.navigateByUrl('/login');
  }
}
