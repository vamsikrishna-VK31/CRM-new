import { CurrencyPipe } from '@angular/common';
import { HttpClient, HttpHeaders } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { finalize } from 'rxjs';

interface RequestId { requestId: string }
type Channel = 'EMAIL' | 'SMS';
type NotificationScenario = 'DELIVER' | 'RETRY_ONCE' | 'SUPPRESS';
type DeliveryStatus = 'SIMULATED_DELIVERED' | 'RETRY_PENDING' | 'SUPPRESSED';
interface Delivery extends RequestId { channel: Channel; scenario: NotificationScenario; status: DeliveryStatus; attempts: number }
interface SendTest extends RequestId { channel: Channel; scenario: NotificationScenario }
type PaymentScenario = 'EXACT_SETTLEMENT' | 'AMOUNT_MISMATCH' | 'DUPLICATE_EVENT';
type PaymentStatus = 'MATCHED' | 'MISMATCH' | 'DUPLICATE_IGNORED';
interface PaymentTest extends RequestId { scenario: PaymentScenario }
interface PaymentRun extends PaymentTest {
  status: PaymentStatus; expectedAmount: number; reportedAmount: number; matchedAmount: number; eventsSeen: number;
}

class SandboxView<Request extends RequestId, Result extends RequestId, Listing extends { enabled: boolean }> {
  readonly enabled = signal<boolean|null>(null);
  readonly busy = signal(false);
  readonly rows = signal<Result[]>([]);
  readonly pending = signal<Request|null>(null);
  readonly notice = signal('');
  readonly error = signal('');

  constructor(
    private readonly endpoint: string, private readonly token: () => string, private readonly http: HttpClient,
    private readonly destroy: DestroyRef, private readonly records: (value: Listing) => Result[],
    private readonly outcome: (value: Result) => string,
  ) {}

  private headers(): HttpHeaders {
    return new HttpHeaders({Authorization: 'Bearer ' + this.token()});
  }

  load(): void {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.http.get<Listing>(this.endpoint, {headers: this.headers()})
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.busy.set(false)))
      .subscribe({
        next: data => {
          this.enabled.set(data.enabled);
          const rows = this.records(data);
          this.rows.set(rows);
          if (rows.some(row => row.requestId === this.pending()?.requestId)) this.pending.set(null);
        },
        error: () => this.error.set('Could not check this sandbox.'),
      });
  }

  start(build: (requestId: string) => Request): void {
    if (this.busy() || this.pending() || !this.enabled()) return;
    const requestId = globalThis.crypto?.randomUUID?.();
    if (!requestId) {
      this.error.set('Open CRM-New over HTTPS or on localhost to start a new test.');
      return;
    }
    this.pending.set(build(requestId));
    this.resend();
  }

  resend(): void {
    const request = this.pending();
    if (request) this.write(this.endpoint, request, true);
  }

  action(requestId: string, suffix: 'retry'): void {
    this.write(this.endpoint + '/' + encodeURIComponent(requestId) + '/' + suffix, null, false);
  }

  private write(path: string, body: Request|null, creating: boolean): void {
    if (this.busy() || !this.enabled()) return;
    this.busy.set(true);
    this.error.set('');
    this.notice.set('');
    this.http.post<Result>(path, body, {headers: this.headers()})
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.busy.set(false)))
      .subscribe({
        next: row => {
          if (creating) this.pending.set(null);
          this.rows.update(rows => [row, ...rows.filter(existing => existing.requestId !== row.requestId)].slice(0, 50));
          this.notice.set(this.outcome(row));
        },
        error: response => {
          const uncertain = response.status === 0 || response.status >= 500;
          if (creating && !uncertain) this.pending.set(null);
          this.error.set(uncertain ? 'Result unconfirmed. Check the history or retry the same request.' : 'The sandbox declined this test. Refresh the sandbox and try again.');
        },
      });
  }
}

@Component({
  selector: 'crm-integration-sandbox',
  imports: [FormsModule, MatButtonModule, CurrencyPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <article class="panel" aria-labelledby="sandbox-notifications-heading">
      <div class="table-toolbar">
        <div>
          <h2 id="sandbox-notifications-heading">Email and SMS sandbox</h2>
          <p>Test synthetic delivery, retries and suppression. No real email or SMS is sent.</p>
        </div>
        <button mat-button type="button" (click)="notification.load()" [disabled]="notification.busy()">Check notification sandbox</button>
      </div>
      @if (notification.enabled() === false) { <p>Disabled on this server.</p> }
      @if (notification.notice()) { <p role="status">{{notification.notice()}}</p> }
      @if (notification.error()) { <p role="alert">{{notification.error()}}</p> }
      @if (notification.enabled()) {
        <form (ngSubmit)="startNotification()" class="sandbox-form">
          <div class="field"><label for="sandbox-channel">Delivery channel</label>
            <select id="sandbox-channel" name="channel" [(ngModel)]="channel" [disabled]="notification.busy() || !!notification.pending()">
              <option value="EMAIL">Email</option><option value="SMS">SMS</option>
            </select>
          </div>
          <div class="field"><label for="sandbox-delivery-scenario">Delivery scenario</label>
            <select id="sandbox-delivery-scenario" name="scenario" [(ngModel)]="notificationScenario" [disabled]="notification.busy() || !!notification.pending()">
              <option value="DELIVER">Delivery succeeds</option>
              <option value="RETRY_ONCE">First attempt fails</option>
              <option value="SUPPRESS">Recipient suppressed</option>
            </select>
          </div>
          <button mat-flat-button type="submit" [disabled]="notification.busy() || !!notification.pending()">Run synthetic delivery</button>
          @if (notification.pending()) {
            <button mat-stroked-button type="button" [disabled]="notification.busy()" (click)="notification.resend()">Retry same delivery request</button>
          }
        </form>
        @if (notification.rows().length) {
          <div class="table-scroll" tabindex="0" aria-label="Synthetic delivery results">
            <table>
              <thead><tr><th scope="col">Channel</th><th scope="col">Result</th><th scope="col">Attempts</th><th scope="col">Action</th></tr></thead>
              <tbody>@for (row of notification.rows(); track row.requestId) {
                <tr><td>{{row.channel === 'EMAIL' ? 'Email' : 'SMS'}}</td><td>{{deliveryLabel(row.status)}}</td>
                  <td>{{row.attempts}}</td><td>@if (row.status === 'RETRY_PENDING') {
                    <button mat-button type="button" [disabled]="notification.busy()" (click)="notification.action(row.requestId, 'retry')">Retry simulated delivery</button>
                  }</td></tr>
              }</tbody>
            </table>
          </div>
        } @else { <p>No synthetic deliveries yet.</p> }
      }
    </article>

    <article class="panel" aria-labelledby="sandbox-payment-heading">
      <div class="table-toolbar">
        <div>
          <h2 id="sandbox-payment-heading">Payment reconciliation sandbox</h2>
          <p>Test settlement and duplicate events against synthetic amounts. No payments are sent or recorded in the business ledger.</p>
        </div>
        <button mat-button type="button" (click)="payment.load()" [disabled]="payment.busy()">Check payment sandbox</button>
      </div>
      @if (payment.enabled() === false) { <p>Disabled on this server.</p> }
      @if (payment.notice()) { <p role="status">{{payment.notice()}}</p> }
      @if (payment.error()) { <p role="alert">{{payment.error()}}</p> }
      @if (payment.enabled()) {
        <form (ngSubmit)="startPayment()" class="sandbox-form">
          <div class="field"><label for="sandbox-payment-scenario">Payment scenario</label>
            <select id="sandbox-payment-scenario" name="scenario" [(ngModel)]="paymentScenario" [disabled]="payment.busy() || !!payment.pending()">
              <option value="EXACT_SETTLEMENT">Exact settlement</option>
              <option value="AMOUNT_MISMATCH">Amount mismatch</option>
              <option value="DUPLICATE_EVENT">Duplicate event</option>
            </select>
          </div>
          <button mat-flat-button type="submit" [disabled]="payment.busy() || !!payment.pending()">Run synthetic payment test</button>
          @if (payment.pending()) {
            <button mat-stroked-button type="button" [disabled]="payment.busy()" (click)="payment.resend()">Retry same payment request</button>
          }
        </form>
        @if (payment.rows().length) {
          <div class="table-scroll" tabindex="0" aria-label="Synthetic payment results">
            <table>
              <thead><tr><th scope="col">Result</th><th scope="col">Expected</th><th scope="col">Reported</th>
                <th scope="col">Matched</th><th scope="col">Events seen</th></tr></thead>
              <tbody>@for (row of payment.rows(); track row.requestId) {
                <tr><td>{{paymentLabel(row.status)}}</td><td>{{row.expectedAmount | currency:'INR'}}</td>
                  <td>{{row.reportedAmount | currency:'INR'}}</td><td>{{row.matchedAmount | currency:'INR'}}</td>
                  <td>{{row.eventsSeen}}</td></tr>
              }</tbody>
            </table>
          </div>
        } @else { <p>No synthetic payments yet.</p> }
      }
    </article>
  `,
  styles: [`
    :host{display:grid;gap:1rem;margin-block-start:1rem}
    .sandbox-form{display:flex;flex-wrap:wrap;align-items:end;gap:12px;margin-block:1rem}
    .sandbox-form .field{display:grid;gap:4px}
    .sandbox-form select{min-width:10rem;max-width:100%}
  `]
})
export class IntegrationSandboxComponent {
  readonly token = input.required<string>();
  private readonly http = inject(HttpClient);
  private readonly destroy = inject(DestroyRef);
  readonly notification = new SandboxView<SendTest, Delivery, { enabled: boolean; messages: Delivery[] }>(
    '/api/admin/notification-sandbox', () => this.token(), this.http, this.destroy, data => data.messages,
    row => this.deliveryLabel(row.status),
  );
  readonly payment = new SandboxView<PaymentTest, PaymentRun, { enabled: boolean; runs: PaymentRun[] }>(
    '/api/admin/payment-sandbox', () => this.token(), this.http, this.destroy, data => data.runs,
    row => this.paymentLabel(row.status),
  );
  channel: Channel = 'EMAIL';
  notificationScenario: NotificationScenario = 'DELIVER';
  paymentScenario: PaymentScenario = 'EXACT_SETTLEMENT';

  deliveryLabel(status: DeliveryStatus): string {
    return { SIMULATED_DELIVERED:'Simulated delivery complete', RETRY_PENDING:'Retry pending', SUPPRESSED:'Suppressed' }[status];
  }

  paymentLabel(status: PaymentStatus): string {
    return { MATCHED:'Matched', MISMATCH:'Amount mismatch', DUPLICATE_IGNORED:'Duplicate ignored' }[status];
  }

  startNotification(): void {
    this.notification.start(requestId => ({requestId, channel: this.channel, scenario: this.notificationScenario}));
  }

  startPayment(): void {
    this.payment.start(requestId => ({requestId, scenario: this.paymentScenario}));
  }
}
