import { AsyncPipe, isPlatformBrowser } from '@angular/common';
import { ChangeDetectionStrategy, Component, PLATFORM_ID, inject } from '@angular/core';
import { LanguageService, Product, ProductService } from '@spartacus/core';
import { CurrentProductService } from '@spartacus/storefront';
import { Observable, combineLatest, of } from 'rxjs';
import { distinctUntilChanged, filter, map, startWith, switchMap } from 'rxjs/operators';
import { formatMoney } from '../retail-variant';
import { RETAIL_PRICE_SCOPE, retailPricing } from '../services/retail-pricing';

interface View {
  price: string;
  was: string;
  savings: string;
  percent: number;
}

/**
 * The price on the product page (replaces the PDP.PRICE outlet of Spartacus' product summary):
 * the price, and when the product has a was price (classification `retailPricing`) the was price
 * struck through with the savings.
 */
@Component({
  selector: 'retail-pdp-price',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AsyncPipe],
  template: `
    @if (view$ | async; as view) {
      <div class="retail-price" [class.is-sale]="!!view.was">
        <span class="retail-price__now">{{ view.price }}</span>
        @if (view.was) {
          <span class="retail-price__was">Was <s>{{ view.was }}</s></span>
          <span class="retail-price__save">Save {{ view.savings }} ({{ view.percent }}%)</span>
        }
      </div>
    }
  `,
})
export class RetailPdpPriceComponent {
  private readonly products = inject(ProductService);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly language = inject(LanguageService);

  readonly view$: Observable<View> = inject(CurrentProductService)
    .getProduct()
    .pipe(
      filter((product): product is Product => Boolean(product?.code)),
      distinctUntilChanged((a, b) => a.code === b.code && a.price?.value === b.price?.value),
      switchMap((product) =>
        combineLatest([
          of(product),
          this.browser
            ? this.products.get(product.code!, RETAIL_PRICE_SCOPE).pipe(startWith(undefined))
            : of(undefined),
          this.language.getActive(),
        ]),
      ),
      map(([product, extras, lang]) => {
        const pricing = retailPricing(product.price, extras);
        const currency = product.price?.currencyIso;
        return {
          price: product.price?.formattedValue ?? '',
          was: pricing.was ? formatMoney(pricing.was, currency, lang) : '',
          savings: pricing.savings ? formatMoney(pricing.savings, currency, lang, true) : '',
          percent: pricing.percent ?? 0,
        };
      }),
    );
}
