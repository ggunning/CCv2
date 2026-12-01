import { isPlatformBrowser } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, DestroyRef, inject, PLATFORM_ID, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActiveCartFacade } from '@spartacus/cart/base/root';
import { OCC_USER_ID_ANONYMOUS, OccEndpointsService, UserIdService } from '@spartacus/core';
import { combineLatest } from 'rxjs';
import { debounceTime, distinctUntilChanged, filter, map } from 'rxjs/operators';

/** Answer of casiserviceocc's GET /users/{userId}/casiengagement/carts/{cartId}. */
interface CartClock {
  show?: boolean;
  thresholdSeconds: number;
  idleSeconds: number;
  status: 'WAITING' | 'SENDING' | 'SENT' | 'FAILED' | 'ANONYMOUS' | 'EMPTY' | 'OFF';
  sentAt?: string;
  message?: string;
}

/**
 * Cart page: the abandoned-cart clock. Commerce reports a cart with a known email address to SAP Engagement Cloud
 * (event casi_cart_abandoned) once nobody changed it for a while: 60 seconds in this demo shop
 * (casiserviceocc.ec.cartAbandonSeconds). One small, muted line counts down to that moment and then says that the
 * event went out; changing the cart starts the clock again. The clock is Commerce's (the cart's last change), so a
 * reload does not reset it. Shown below the cart's items (after the CMS component "CartComponent"); hidden while
 * Engagement Cloud is not connected (status OFF) or the property casiserviceocc.ec.cartTimer is false.
 */
@Component({
  selector: 'casi-cart-timer',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (clock(); as c) {
      @if (c.show !== false && c.status !== 'OFF' && c.status !== 'EMPTY') {
        <p class="casi-cart-timer" role="status" aria-live="off">
          @switch (c.status) {
            @case ('WAITING') {
              Abandoned-cart timer <span class="casi-cart-timer__time">{{ display() }}</span>: if nothing changes, this
              cart is reported to SAP Engagement Cloud.
            }
            @case ('SENDING') {
              Abandoned-cart timer: time is up, reporting this cart to SAP Engagement Cloud…
            }
            @case ('SENT') {
              Abandoned-cart timer: reported to SAP Engagement Cloud at {{ sentTime() }}. Change the cart to start again.
            }
            @case ('FAILED') {
              Abandoned-cart timer: time is up, but the cart could not be reported ({{ c.message }}).
            }
            @default {
              Abandoned-cart timer: {{ c.message }}.
            }
          }
        </p>
      }
    }
  `,
  styles: [
    `
      .casi-cart-timer {
        margin: 1.5rem 0 0;
        font-size: 0.8125rem;
        line-height: 1.4;
        color: var(--cx-color-secondary, #6c7079);
      }
      .casi-cart-timer__time {
        font-variant-numeric: tabular-nums;
      }
    `,
  ],
})
export class CasiCartTimerComponent {
  readonly clock = signal<CartClock | null>(null);
  /** Seconds left until the cart counts as abandoned. */
  readonly remaining = signal(0);
  readonly display = computed(() => {
    const seconds = this.remaining();
    return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
  });
  readonly sentTime = computed(() => {
    const sentAt = this.clock()?.sentAt;
    return sentAt ? new Date(sentAt).toLocaleTimeString() : '';
  });

  private readonly http = inject(HttpClient);
  private url = '';
  private loadedAt = 0;
  private loading = false;

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) {
      return;
    }
    const occ = inject(OccEndpointsService);
    const destroyRef = inject(DestroyRef);
    combineLatest([inject(ActiveCartFacade).getActive(), inject(UserIdService).getUserId()])
      .pipe(
        map(([cart, userId]) => ({
          userId,
          cartId: userId === OCC_USER_ID_ANONYMOUS ? cart?.guid : cart?.code,
          // anything that changes when the shopper changes the cart
          stamp: `${cart?.entries?.length ?? 0}|${cart?.totalItems ?? 0}|${cart?.totalPrice?.value ?? 0}`,
        })),
        filter((cart) => !!cart.cartId),
        distinctUntilChanged((a, b) => a.userId === b.userId && a.cartId === b.cartId && a.stamp === b.stamp),
        debounceTime(600),
        takeUntilDestroyed(destroyRef),
      )
      .subscribe((cart) => {
        this.url = occ.buildUrl('casiEngagementCart', { urlParams: { userId: cart.userId, cartId: cart.cartId as string } });
        this.load();
      });
    const ticker = setInterval(() => this.tick(), 1000);
    destroyRef.onDestroy(() => clearInterval(ticker));
  }

  /** Every second: move the clock, and ask Commerce again when the time is up (or now and then). */
  private tick(): void {
    const clock = this.clock();
    if (!this.url) {
      return;
    }
    const sinceLoad = (Date.now() - this.loadedAt) / 1000;
    if (!clock) {
      if (sinceLoad >= 30) {
        this.load();
      }
      return;
    }
    if (clock.status === 'WAITING') {
      const left = Math.max(0, Math.ceil(clock.thresholdSeconds - clock.idleSeconds - sinceLoad));
      this.remaining.set(left);
      if ((left === 0 && sinceLoad >= 2) || sinceLoad >= 15) {
        this.load();
      }
    } else if (clock.status === 'SENDING' && sinceLoad >= 2) {
      this.load();
    } else if (sinceLoad >= 30) {
      this.load();
    }
  }

  private load(): void {
    if (this.loading || !this.url) {
      return;
    }
    this.loading = true;
    this.http.get<CartClock>(this.url).subscribe({
      next: (clock) => {
        this.loading = false;
        this.loadedAt = Date.now();
        this.clock.set(clock);
        this.remaining.set(Math.max(0, Math.ceil(clock.thresholdSeconds - clock.idleSeconds)));
      },
      error: () => {
        // an older build without the endpoint, or the cart is gone: show nothing, try again later
        this.loading = false;
        this.loadedAt = Date.now();
        this.clock.set(null);
      },
    });
  }
}
