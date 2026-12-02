import { isPlatformBrowser } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  PLATFORM_ID,
  computed,
  inject,
  input,
  signal,
} from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ActiveCartFacade } from '@spartacus/cart/base/root';
import { LanguageService, Product, ProductService, UrlModule } from '@spartacus/core';
import { MediaModule } from '@spartacus/storefront';
import { of } from 'rxjs';
import { distinctUntilChanged, map, switchMap } from 'rxjs/operators';
import { formatMoney } from '../retail-variant';
import { RETAIL_PRICE_SCOPE, retailPricing } from '../services/retail-pricing';
import { RetailStarsComponent } from './retail-stars.component';

/**
 * The product card of every shelf and of the category/search results: picture, brand, name,
 * stars with the review count, price, was price with the savings, an optional badge and a quick
 * "Add" button (products that need a choice first, i.e. variants, link to their page instead).
 * In a deals shelf the picture carries a sale sticker.
 *
 * Brand, review count, was price and badge are not in search results: the card loads them with
 * the `retailPrice` product scope (one small request per card, in the browser only).
 */
@Component({
  selector: 'retail-product-card',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, UrlModule, MediaModule, RetailStarsComponent],
  host: {
    class: 'retail-card',
    '[class.retail-card--list]': "layout() === 'list'",
    '[class.retail-card--sale]': '!!pricing().was',
  },
  template: `
    @let p = product();
    <a
      class="retail-card__media"
      [routerLink]="{ cxRoute: 'product', params: p } | cxUrl"
      tabindex="-1"
      aria-hidden="true"
    >
      <cx-media [container]="p.images?.['PRIMARY']" format="product" [alt]="p.name ?? ''"></cx-media>
      @if (deal()) {
        <span class="retail-card__sticker">
          @if (pricing().percent) {
            <b>-{{ pricing().percent }}%</b>
          } @else {
            <b>Deal</b>
          }
        </span>
      }
      @if (pricing().badge) {
        <span class="retail-card__badge">{{ pricing().badge }}</span>
      }
    </a>
    <div class="retail-card__body">
      @if (brand()) {
        <span class="retail-card__brand">{{ brand() }}</span>
      }
      <a class="retail-card__name" [routerLink]="{ cxRoute: 'product', params: p } | cxUrl">{{ p.name }}</a>
      @if (rating()) {
        <retail-stars [rating]="rating()" [count]="reviews()"></retail-stars>
      }
      @if (layout() === 'list' && p.summary) {
        <p class="retail-card__summary">{{ p.summary }}</p>
      }
      <div class="retail-card__price">
        <span class="retail-card__now">{{ priceText() }}</span>
        @if (pricing().was) {
          <s class="retail-card__was" aria-label="Was price">{{ wasText() }}</s>
          <span class="retail-card__save">Save {{ savingsText() }}</span>
        }
      </div>
      @if (p.stock?.stockLevelStatus === 'outOfStock') {
        <span class="retail-card__stock is-out">Out of stock online</span>
      } @else if (p.stock?.stockLevelStatus === 'lowStock') {
        <span class="retail-card__stock is-low">Only a few left</span>
      }
      <div class="retail-card__actions">
        @if (canAdd()) {
          <button
            type="button"
            class="retail-card__add"
            [class.is-added]="added()"
            (click)="add()"
            [attr.aria-label]="'Add ' + (p.name ?? '') + ' to basket'"
          >
            {{ added() ? 'Added ✓' : 'Add' }}
          </button>
        } @else {
          <a class="retail-card__options" [routerLink]="{ cxRoute: 'product', params: p } | cxUrl">
            {{ p.stock?.stockLevelStatus === 'outOfStock' ? 'View' : 'Choose options' }}
          </a>
        }
      </div>
    </div>
  `,
})
export class RetailProductCardComponent {
  private readonly products = inject(ProductService);
  private readonly cart = inject(ActiveCartFacade);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));

  readonly product = input.required<Product>();
  /** In a deals shelf: show the sale sticker. */
  readonly deal = input(false);
  readonly layout = input<'grid' | 'list'>('grid');

  private readonly lang = toSignal(inject(LanguageService).getActive(), { initialValue: 'en' });

  /** Brand, reviews and classifications (was price, badge) of the product. */
  readonly extras = toSignal(
    toObservable(this.product).pipe(
      map((p) => p?.code ?? ''),
      distinctUntilChanged(),
      switchMap((code) => (this.browser && code ? this.products.get(code, RETAIL_PRICE_SCOPE) : of(undefined))),
    ),
    { initialValue: undefined },
  );

  readonly pricing = computed(() => retailPricing(this.product().price, this.extras()));
  readonly brand = computed(() => this.product().manufacturer || this.extras()?.manufacturer || '');
  readonly rating = computed(() => this.product().averageRating ?? this.extras()?.averageRating);
  readonly reviews = computed(() => this.extras()?.numberOfReviews ?? this.product().numberOfReviews);
  readonly currency = computed(
    () => this.product().price?.currencyIso ?? this.extras()?.price?.currencyIso,
  );
  readonly priceText = computed(
    () => this.product().price?.formattedValue ?? this.extras()?.price?.formattedValue ?? '',
  );
  readonly wasText = computed(() => {
    const was = this.pricing().was;
    return was ? formatMoney(was, this.currency(), this.lang()) : '';
  });
  readonly savingsText = computed(() => {
    const savings = this.pricing().savings;
    return savings ? formatMoney(savings, this.currency(), this.lang(), true) : '';
  });

  readonly canAdd = computed(() => {
    const p = this.product();
    // search results name the product itself as its base product; a real variant names another
    const isVariant = Boolean(p.baseProduct) && p.baseProduct !== p.code;
    const needsChoice =
      Boolean(p.multidimensional) ||
      Boolean(p.variantOptions?.length) ||
      Boolean((p as { configurable?: boolean }).configurable);
    return p.purchasable !== false && !isVariant && !needsChoice && p.stock?.stockLevelStatus !== 'outOfStock';
  });

  /** The button shows a tick for a moment after adding. */
  readonly added = signal(false);

  add(): void {
    const code = this.product().code;
    if (!code) {
      return;
    }
    this.cart.addEntry(code, 1);
    this.added.set(true);
    setTimeout(() => this.added.set(false), 1600);
  }
}
