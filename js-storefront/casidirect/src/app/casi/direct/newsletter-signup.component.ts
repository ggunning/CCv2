import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { OccEndpointsService } from '@spartacus/core';
import { EMAIL, errorMessage } from './newsletter';

/**
 * Newsletter sign-up without an account (CMS flex component "CasiNewsletterSignupComponent", in the footer).
 * POST /{site}/newsletter sends a confirmation mail; nothing is sent until the link in it is opened. The answer
 * is the same for a new and a known address.
 */
@Component({
  selector: 'casi-newsletter-signup',
  imports: [FormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="casi-newsletter" aria-labelledby="casi-newsletter-title">
      <h3 id="casi-newsletter-title">Newsletter</h3>
      @if (sent()) {
        <p role="status">Almost done: please open the link in the mail we just sent to {{ sent() }}.</p>
      } @else {
        <form (ngSubmit)="submit()" novalidate>
          <label for="casi-newsletter-email">News and offers from CASI Direct by e-mail</label>
          <div class="casi-newsletter-row">
            <input id="casi-newsletter-email" class="form-control" type="email" name="email" autocomplete="email"
                   placeholder="you@example.com" [(ngModel)]="email" [attr.aria-invalid]="error() ? true : null"
                   aria-describedby="casi-newsletter-hint" required />
            <button class="btn btn-primary" type="submit" [disabled]="busy()">Subscribe</button>
          </div>
          <p id="casi-newsletter-hint" class="casi-newsletter-hint">
            We send you a mail to confirm. You can unsubscribe at any time.
          </p>
          @if (error()) {
            <p class="casi-newsletter-error" role="alert">{{ error() }}</p>
          }
        </form>
      }
    </section>
  `,
})
export class CasiNewsletterSignupComponent {
  private readonly http = inject(HttpClient);
  private readonly occ = inject(OccEndpointsService);

  email = '';
  readonly busy = signal(false);
  readonly error = signal('');
  readonly sent = signal('');

  submit(): void {
    const email = this.email.trim();
    if (!EMAIL.test(email)) {
      this.error.set('Please check the e-mail address.');
      return;
    }
    this.busy.set(true);
    this.error.set('');
    this.http.post(this.occ.buildUrl('casiNewsletter'), { email, source: 'footer' }).subscribe({
      next: () => {
        this.busy.set(false);
        this.sent.set(email);
      },
      error: (e) => {
        this.busy.set(false);
        this.error.set(errorMessage(e, 'That did not work. Please try again later.'));
      },
    });
  }
}
