import { isPlatformBrowser } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, PLATFORM_ID } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  CartAddEntrySuccessEvent,
  CartRemoveEntrySuccessEvent,
  CartUpdateEntrySuccessEvent,
} from '@spartacus/cart/base/root';
import { AuthService, EventService, OccEndpointsService, UserIdService } from '@spartacus/core';
import { CategoryPageResultsEvent, ProductDetailsPageEvent, SearchPageResultsEvent } from '@spartacus/storefront';
import { EMPTY, merge, Observable } from 'rxjs';
import { catchError, distinctUntilChanged, map, mergeMap, switchMap, take } from 'rxjs/operators';

/** What casiserviceocc's POST /users/{userId}/casiengagement takes. */
interface Tracked {
  type: 'product_viewed' | 'category_viewed' | 'search' | 'cart_updated';
  data: Record<string, string | number | boolean | undefined>;
}

/**
 * No visible output. While someone is signed in, tells casiserviceocc what they look at and put in the cart
 * (POST /users/{userId}/casiengagement); Commerce passes it on to SAP Engagement Cloud as engagement events
 * (casi_product_viewed, casi_category_viewed, casi_search, casi_cart_updated). Anonymous visitors are not
 * reported: Engagement Cloud needs a contact to attach an event to. A failed call is dropped silently.
 * Orders and abandoned carts are reported by Commerce itself.
 */
@Component({
  selector: 'casi-engagement-tracker',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: '',
})
export class CasiEngagementTrackerComponent {
  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) {
      return;
    }
    const http = inject(HttpClient);
    const occ = inject(OccEndpointsService);
    const userIdService = inject(UserIdService);
    const events = inject(EventService);

    // A page event can fire again for the same page (results reloaded): report each page once in a row.
    const once = (source: Observable<Tracked>) =>
      source.pipe(distinctUntilChanged((a, b) => JSON.stringify(a) === JSON.stringify(b)));
    const tracked$: Observable<Tracked> = merge(
      once(
        events.get(ProductDetailsPageEvent).pipe(
          map((e): Tracked => ({
            type: 'product_viewed',
            data: {
              code: e.code,
              name: e.name,
              category: e.categories?.[0]?.code,
              price: e.price?.value,
              currency: e.price?.currencyIso,
            },
          })),
        ),
      ),
      once(
        events.get(CategoryPageResultsEvent).pipe(
          map((e): Tracked => ({
            type: 'category_viewed',
            data: { code: e.categoryCode, name: e.categoryName, results: Number(e.numberOfResults) },
          })),
        ),
      ),
      once(
        events.get(SearchPageResultsEvent).pipe(
          map((e): Tracked => ({ type: 'search', data: { term: e.searchTerm, results: Number(e.numberOfResults) } })),
        ),
      ),
      events.get(CartAddEntrySuccessEvent).pipe(
        map((e): Tracked => ({
          type: 'cart_updated',
          data: { action: 'added', cart: e.cartCode, product: e.productCode, quantity: e.quantityAdded ?? e.quantity },
        })),
      ),
      events.get(CartUpdateEntrySuccessEvent).pipe(
        map((e): Tracked => ({
          type: 'cart_updated',
          data: { action: 'changed', cart: e.cartCode, product: e.entry?.product?.code, quantity: e.quantity },
        })),
      ),
      events.get(CartRemoveEntrySuccessEvent).pipe(
        map((e): Tracked => ({
          type: 'cart_updated',
          data: { action: 'removed', cart: e.cartCode, product: e.entry?.product?.code, quantity: 0 },
        })),
      ),
    );

    inject(AuthService)
      .isUserLoggedIn()
      .pipe(
        distinctUntilChanged(),
        switchMap((loggedIn) => (loggedIn ? tracked$ : EMPTY)),
        mergeMap((event) =>
          userIdService.takeUserId(true).pipe(
            take(1),
            switchMap((userId) => http.post(occ.buildUrl('casiEngagement', { urlParams: { userId } }), event)),
            catchError(() => EMPTY),
          ),
        ),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe();
  }
}
