import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { Classification, I18nModule, ProductScope } from '@spartacus/core';
import { CurrentProductService } from '@spartacus/storefront';
import { Observable } from 'rxjs';
import { map } from 'rxjs/operators';
import { isRetailPricingClass } from '../services/retail-pricing';

/**
 * The specifications tab (ProductSpecsTabComponent): Spartacus' table of the product's
 * classifications, without the `retailPricing` class (was price and badge are shop data, not
 * product specifications).
 */
@Component({
  selector: 'retail-product-specs',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AsyncPipe, I18nModule],
  template: `
    @if (classes$ | async; as classes) {
      <div class="container">
        <h2>{{ 'productDetails.specification' | cxTranslate }}</h2>
        @for (group of classes; track group.code) {
          <table>
            <tr>
              <th colspan="2">{{ group.name }}</th>
            </tr>
            @for (feature of group.features ?? []; track feature.code) {
              <tr>
                <td>{{ feature.name }}</td>
                <td>
                  <ul>
                    @for (value of feature.featureValues ?? []; track $index) {
                      <li>
                        {{ value.value }}
                        @if (feature.featureUnit?.symbol && feature.featureUnit?.unitType !== '300') {
                          <span>{{ feature.featureUnit?.symbol }}</span>
                        }
                      </li>
                    }
                  </ul>
                </td>
              </tr>
            }
          </table>
        } @empty {
          <p class="retail-specs__none">No specifications for this product.</p>
        }
      </div>
    }
  `,
})
export class RetailProductSpecsComponent {
  readonly classes$: Observable<Classification[]> = inject(CurrentProductService)
    .getProduct(ProductScope.ATTRIBUTES)
    .pipe(map((product) => (product?.classifications ?? []).filter((c) => !isRetailPricingClass(c))));
}
