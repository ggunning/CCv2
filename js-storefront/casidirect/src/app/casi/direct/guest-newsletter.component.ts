import { AsyncPipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { OccEndpointsService } from '@spartacus/core';
import { Order, OrderFacade } from '@spartacus/order/root';
import { map } from 'rxjs/operators';
import { errorMessage } from './newsletter';
import { REGISTRABLE } from './products';

/**
 * Order confirmation of a guest: next to Spartacus' "create an account" (which keeps the order and makes the guest
 * a customer), an offer of the newsletter for the address of the order. Double opt-in like the footer box: the
 * guest gets a mail to confirm. Shown after the CMS component "OrderConfirmationThankMessageComponent".
 */
@Component({
  selector: 'casi-guest-newsletter',
  imports: [AsyncPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (guestKit$ | async) {
      <p class="casi-guest-register" role="note">
        Keep your account above and your kit is registered for you, with its 2-year warranty. You can also register
        it later with the serial number inside the box lid.
      </p>
    }
    @if (guestEmail$ | async; as email) {
      <section class="casi-guest-newsletter" aria-labelledby="casi-guest-newsletter-title">
        <h3 id="casi-guest-newsletter-title">Stay in touch</h3>
        @if (sent()) {
          <p role="status">Please open the link in the mail we just sent to {{ email }}.</p>
        } @else {
          <p>Get news and offers from CASI Direct at {{ email }}. We send you a mail to confirm first.</p>
          <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="subscribe(email)">
            Send me the newsletter
          </button>
          @if (error()) {
            <p class="casi-newsletter-error" role="alert">{{ error() }}</p>
          }
        }
      </section>
    }
  `,
})
export class CasiGuestNewsletterComponent {
  private readonly http = inject(HttpClient);
  private readonly occ = inject(OccEndpointsService);

  readonly busy = signal(false);
  readonly sent = signal(false);
  readonly error = signal('');

  /** The guest's address (where Spartacus' own guest form takes it from), or '' for a signed-in customer. */
  readonly guestEmail$ = inject(OrderFacade)
    .getOrderDetails()
    .pipe(
      map((order: Order | undefined) =>
        order?.guestCustomer ? (order.paymentInfo?.billingAddress?.email ?? order.deliveryAddress?.email ?? '') : '',
      ),
    );

  /** True when a guest bought a kit with a serial number (registration needs an account). */
  readonly guestKit$ = inject(OrderFacade)
    .getOrderDetails()
    .pipe(
      map((order: Order | undefined) =>
        !!order?.guestCustomer && (order.entries ?? []).some((e) => REGISTRABLE.includes(e.product?.code ?? '')),
      ),
    );

  subscribe(email: string): void {
    this.busy.set(true);
    this.error.set('');
    this.http.post(this.occ.buildUrl('casiNewsletter'), { email, source: 'checkout' }).subscribe({
      next: () => {
        this.busy.set(false);
        this.sent.set(true);
      },
      error: (e) => {
        this.busy.set(false);
        this.error.set(errorMessage(e, 'That did not work. Please try again later.'));
      },
    });
  }
}
