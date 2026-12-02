import { AsyncPipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  NgZone,
  afterNextRender,
  inject,
  signal,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { PickupLocationsSearchFacade, PreferredStoreFacade } from '@spartacus/pickup-in-store/root';
import { Product, Stock, UrlModule } from '@spartacus/core';
import { CurrentProductService } from '@spartacus/storefront';
import { Observable, combineLatest, of } from 'rxjs';
import { catchError, distinctUntilChanged, filter, map, startWith, switchMap } from 'rxjs/operators';

interface StoreName {
  name: string;
  displayName: string;
}

/** The shopper's preferred store (pickup in store keeps it in local storage), null when none. */
function preferredStore(facade: PreferredStoreFacade): Observable<StoreName | null> {
  return facade.getPreferredStore$().pipe(
    map((store) => (store?.name ? { name: store.name, displayName: store.displayName || store.name } : null)),
    catchError(() => of(null)),
    startWith(null),
    distinctUntilChanged((a, b) => a?.name === b?.name),
  );
}

/**
 * CMSFlexComponent `RetailMyStoreComponent` (header): the shopper's preferred store (pickup in
 * store's PreferredStoreFacade), linked to the store finder; "Choose your store" when none.
 */
@Component({
  selector: 'retail-my-store',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AsyncPipe, RouterLink, UrlModule],
  template: `
    @let store = store$ | async;
    <a class="retail-my-store__link" [routerLink]="{ cxRoute: 'storeFinder' } | cxUrl">
      <span class="retail-my-store__icon" aria-hidden="true"></span>
      <span class="retail-my-store__text">
        @if (store) {
          <small>My store</small>
          <b>{{ store.displayName }}</b>
        } @else {
          <small>Click and collect</small>
          <b>Choose your store</b>
        }
      </span>
    </a>
  `,
})
export class RetailMyStoreComponent {
  readonly store$ = preferredStore(inject(PreferredStoreFacade));
}

interface PromiseView {
  store: StoreName | null;
  /** Stock of the product at the store: undefined while loading or unknown. */
  stock: Stock | undefined;
  pickup: boolean;
}

/**
 * CMSFlexComponent `RetailDeliveryPromiseComponent` (product page, next to the buy box):
 *  - delivery: "Order within 5h 12m for delivery in 1–3 working days" (until 8 pm local time);
 *  - click and collect at my store with that store's stock (pickup in store), or a link to choose a store;
 *  - free returns.
 * The countdown is computed in the browser only; the server writes the plain promise.
 */
@Component({
  selector: 'retail-delivery-promise',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AsyncPipe, RouterLink, UrlModule],
  template: `
    <ul>
      <li class="retail-promise__delivery">
        <span class="retail-promise__icon" aria-hidden="true">&#128666;</span>
        <span>
          <b>Delivery</b>
          @if (cutoff()) {
            Order within <em>{{ cutoff() }}</em> for delivery in 1–3 working days
          } @else {
            Free over the threshold, most items arrive in 1–3 working days
          }
        </span>
      </li>
      @if (view$ | async; as view) {
        <li class="retail-promise__pickup" [class.is-off]="!view.pickup">
          <span class="retail-promise__icon" aria-hidden="true">&#127978;</span>
          <span>
            <b>Click and collect</b>
            @if (!view.pickup) {
              Not available for this item: delivery only
            } @else if (!view.store) {
              Free, ready in 2 hours.
              <a [routerLink]="{ cxRoute: 'storeFinder' } | cxUrl">Choose a store</a>
            } @else if (!view.stock) {
              Checking stock at <strong>{{ view.store.displayName }}</strong>…
            } @else if (view.stock.stockLevelStatus === 'outOfStock') {
              <span class="retail-promise__out">Out of stock</span> at <strong>{{ view.store.displayName }}</strong>.
              <a [routerLink]="{ cxRoute: 'storeFinder' } | cxUrl">Try another store</a>
            } @else {
              <span class="retail-promise__in"
                >{{ view.stock.stockLevel ? view.stock.stockLevel + ' in stock' : 'In stock' }}</span
              >
              at <strong>{{ view.store.displayName }}</strong>, ready in 2 hours
            }
          </span>
        </li>
      }
      <li class="retail-promise__returns">
        <span class="retail-promise__icon" aria-hidden="true">&#8634;</span>
        <span><b>Free returns</b> within 30 days, in store or by post</span>
      </li>
    </ul>
  `,
})
export class RetailDeliveryPromiseComponent {
  private readonly locations = inject(PickupLocationsSearchFacade);

  /** "5h 12m" until today's dispatch cut-off (8 pm), '' on the server and after the cut-off. */
  readonly cutoff = signal('');

  readonly view$: Observable<PromiseView> = combineLatest([
    inject(CurrentProductService)
      .getProduct()
      .pipe(
        filter((product): product is Product => Boolean(product?.code)),
        distinctUntilChanged((a, b) => a.code === b.code),
      ),
    preferredStore(inject(PreferredStoreFacade)),
  ]).pipe(
    switchMap(([product, store]) => {
      const pickup = product.availableForPickup !== false;
      if (!pickup || !store) {
        return of({ store, stock: undefined, pickup });
      }
      this.locations.stockLevelAtStore(product.code!, store.name);
      return this.locations.getStockLevelAtStore(product.code!, store.name).pipe(
        map((stock) => ({ store, stock, pickup })),
        catchError(() => of({ store, stock: undefined, pickup })),
      );
    }),
  );

  constructor() {
    const zone = inject(NgZone);
    const destroy = inject(DestroyRef);
    afterNextRender(() => {
      const tick = () => this.cutoff.set(untilCutoff(new Date()));
      tick();
      const timer = zone.runOutsideAngular(() => setInterval(tick, 30_000));
      destroy.onDestroy(() => clearInterval(timer));
    });
  }
}

function untilCutoff(now: Date): string {
  const cutoff = new Date(now);
  cutoff.setHours(20, 0, 0, 0);
  const minutes = Math.floor((cutoff.getTime() - now.getTime()) / 60_000);
  if (minutes <= 0) {
    return '';
  }
  const h = Math.floor(minutes / 60);
  return h ? `${h}h ${minutes % 60}m` : `${minutes}m`;
}
