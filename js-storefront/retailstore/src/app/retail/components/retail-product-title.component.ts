import { AsyncPipe, isPlatformBrowser } from '@angular/common';
import { ChangeDetectionStrategy, Component, PLATFORM_ID, inject } from '@angular/core';
import { Product, ProductService } from '@spartacus/core';
import { CurrentProductService } from '@spartacus/storefront';
import { Observable, combineLatest, of } from 'rxjs';
import { distinctUntilChanged, filter, map, startWith, switchMap, tap } from 'rxjs/operators';
import { RecentlyViewedService } from '../services/recently-viewed.service';
import { RETAIL_PRICE_SCOPE, retailPricing } from '../services/retail-pricing';
import { RetailStarsComponent } from './retail-stars.component';

interface View {
  product: Product;
  brand: string;
  badge: string;
}

/**
 * CMSFlexComponent `RetailProductTitleComponent`, at the top of the buy box: brand (the product's
 * manufacturer), name, stars with the number of reviews (links to the reviews tab) and the
 * product code. It also adds the product to this browser's "recently viewed" list.
 */
@Component({
  selector: 'retail-product-title',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AsyncPipe, RetailStarsComponent],
  template: `
    @if (view$ | async; as view) {
      <div class="retail-title__top">
        @if (view.brand) {
          <span class="retail-title__brand">{{ view.brand }}</span>
        }
        @if (view.badge) {
          <span class="retail-title__badge">{{ view.badge }}</span>
        }
      </div>
      <h1>{{ view.product.name }}</h1>
      <div class="retail-title__meta">
        @if (view.product.averageRating) {
          <a class="retail-title__reviews" href="#reviews" (click)="toReviews($event)">
            <retail-stars [rating]="view.product.averageRating" [count]="view.product.numberOfReviews"></retail-stars>
            <span class="retail-title__rating">{{ view.product.averageRating.toFixed(1) }}</span>
          </a>
        } @else {
          <span class="retail-title__no-reviews">No reviews yet</span>
        }
        <span class="retail-title__code">Item {{ view.product.code }}</span>
      </div>
    }
  `,
})
export class RetailProductTitleComponent {
  private readonly recent = inject(RecentlyViewedService);
  private readonly products = inject(ProductService);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));

  readonly view$: Observable<View> = inject(CurrentProductService)
    .getProduct()
    .pipe(
      filter((product): product is Product => Boolean(product?.code)),
      distinctUntilChanged((a, b) => a.code === b.code && a.averageRating === b.averageRating),
      tap((product) => this.recent.remember(product.code)),
      switchMap((product) =>
        combineLatest([
          of(product),
          this.browser
            ? this.products.get(product.code!, RETAIL_PRICE_SCOPE).pipe(startWith(undefined))
            : of(undefined),
        ]),
      ),
      map(([product, extras]) => ({
        product,
        brand: product.manufacturer || extras?.manufacturer || '',
        badge: retailPricing(product.price, extras).badge ?? '',
      })),
    );

  /** Opens the reviews tab (Spartacus' tab container) and scrolls to it. */
  toReviews(event: Event): void {
    event.preventDefault();
    const doc = (event.target as HTMLElement).ownerDocument;
    const tabs = Array.from(doc.querySelectorAll<HTMLButtonElement>('cx-tab-paragraph-container button, cx-tab button'));
    const reviews = tabs.find((b) => /review/i.test(b.textContent ?? ''));
    reviews?.click();
    (reviews ?? doc.querySelector('cx-tab-paragraph-container'))?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }
}
