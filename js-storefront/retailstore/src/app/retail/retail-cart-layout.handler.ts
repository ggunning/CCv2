import { Injectable, inject } from '@angular/core';
import { ActiveCartFacade, Cart, CartConfig, SelectiveCartFacade } from '@spartacus/cart/base/root';
import { PageLayoutHandler } from '@spartacus/storefront';
import { Observable, combineLatest, of } from 'rxjs';
import { catchError, map, startWith } from 'rxjs/operators';

/**
 * The Retail basket (RetailCartTemplate) shows either the basket (free-delivery bar, items,
 * summary, suggestions) or `RetailCartEmpty`, never both. The standard handler does the same,
 * but only for the standard CartPageTemplate.
 *
 * One exception: an empty basket with items saved for later (save for later is on, see
 * RetailModule) keeps `RetailCartItems`, which holds the save-for-later list, so the shopper can
 * move them back.
 */
@Injectable({ providedIn: 'root' })
export class RetailCartLayoutHandler implements PageLayoutHandler {
  private readonly cart = inject(ActiveCartFacade);
  private readonly selectiveCart = inject(SelectiveCartFacade);
  private readonly config = inject(CartConfig);

  handle(slots$: Observable<string[]>, pageTemplate?: string, section?: string): Observable<string[]> {
    if (pageTemplate !== 'RetailCartTemplate' || section) {
      return slots$;
    }
    return combineLatest([slots$, this.cart.getActive(), this.cart.getLoading(), this.savedForLater()]).pipe(
      map(([slots, cart, loading, saved]) => {
        const hasItems = Boolean(cart?.totalItems);
        if (!hasItems && loading) {
          return [];
        }
        if (hasItems) {
          return slots.filter((slot) => slot !== 'RetailCartEmpty');
        }
        return slots.filter((slot) => slot === 'RetailCartEmpty' || (saved && slot === 'RetailCartItems'));
      }),
    );
  }

  /** Whether the shopper has items saved for later (signed-in shoppers with save for later on). */
  private savedForLater(): Observable<boolean> {
    if (!this.config.cart?.selectiveCart?.enabled) {
      return of(false);
    }
    return this.selectiveCart.getCart().pipe(
      map((cart: Cart) => Boolean(cart?.totalItems)),
      catchError(() => of(false)),
      startWith(false),
    );
  }
}
