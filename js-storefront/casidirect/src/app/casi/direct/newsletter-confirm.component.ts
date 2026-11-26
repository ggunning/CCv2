import { isPlatformBrowser } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, inject, PLATFORM_ID, signal } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { OccEndpointsService } from '@spartacus/core';
import { errorMessage } from './newsletter';

/**
 * The page the newsletter mail links to (CMS flex component "CasiNewsletterConfirmComponent" on the content pages
 * /newsletter/confirm and /newsletter/unsubscribe): sends the token from the link to casiserviceocc and says what
 * happened. Runs in the browser only, so server-side rendering does not confirm by itself.
 */
@Component({
  selector: 'casi-newsletter-confirm',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="casi-newsletter-confirm" aria-live="polite">
      @switch (state()) {
        @case ('working') {
          <p>One moment, please...</p>
        }
        @case ('confirmed') {
          <h1>Thank you!</h1>
          <p>{{ email() }} now gets the CASI Direct newsletter. You can unsubscribe at any time with the link in
            every newsletter.</p>
        }
        @case ('unsubscribed') {
          <h1>You are unsubscribed</h1>
          <p>{{ email() }} gets no more newsletters from CASI Direct.</p>
        }
        @default {
          <h1>This link does not work</h1>
          <p>{{ error() }}</p>
        }
      }
    </section>
  `,
})
export class CasiNewsletterConfirmComponent {
  private readonly http = inject(HttpClient);
  private readonly occ = inject(OccEndpointsService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  readonly state = signal<'working' | 'confirmed' | 'unsubscribed' | 'failed'>('working');
  readonly email = signal('');
  readonly error = signal('');

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) {
      return;
    }
    const token = this.route.snapshot.queryParamMap.get('token') ?? '';
    const unsubscribe = this.router.url.split('?')[0].includes('unsubscribe');
    if (!token) {
      this.fail('The link has no code. Please open it from the mail again.');
      return;
    }
    const endpoint = unsubscribe ? 'casiNewsletterUnsubscribe' : 'casiNewsletterConfirm';
    this.http.post<{ status: string; email?: string }>(this.occ.buildUrl(endpoint), { token }).subscribe({
      next: (body) => {
        this.email.set(body.email ?? 'Your address');
        this.state.set(unsubscribe ? 'unsubscribed' : 'confirmed');
      },
      error: (e) => this.fail(errorMessage(e, 'Please try again later.')),
    });
  }

  private fail(message: string): void {
    this.error.set(message);
    this.state.set('failed');
  }
}
