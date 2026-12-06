import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { Pipe, PipeTransform } from '@angular/core';

export type Paged<T> = {content: T[]; number: number; last: boolean};
export const SUPPLIER_FINANCE = '/api/supplier-settlements';
export const headers = (token: string) => new HttpHeaders({ Authorization: 'Bearer ' + token });
export const validReference = (ref: string, length = 80): boolean =>
  ref.length <= length && /^[A-Za-z0-9][A-Za-z0-9._/-]*$/.test(ref);
export const problem = (err: HttpErrorResponse, fallback: string): string =>
  typeof err.error?.detail === 'string' && err.error.detail.length < 300 ? err.error.detail : fallback;

// Validate and compare currency without binary floating point; send decimal strings to the API.
export function cents(raw: string): bigint | null {
  const match = /^(\d{1,17})(?:\.(\d{1,2}))?$/.exec(raw.trim());
  return match ? BigInt(match[1]) * 100n + BigInt((match[2] ?? '').padEnd(2, '0')) : null;
}

@Pipe({name:'supplierInr'})
export class SupplierInrPipe implements PipeTransform {
  private readonly integers=new Intl.NumberFormat('en-IN');
  transform(raw:string):string {
    const amount=cents(raw);
    if(amount===null)return '—';
    return '₹'+this.integers.format(amount/100n)+'.'+String(amount%100n).padStart(2,'0');
  }
}
