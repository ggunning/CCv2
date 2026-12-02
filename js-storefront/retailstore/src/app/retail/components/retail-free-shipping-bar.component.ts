import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActiveCartFacade } from '@spartacus/cart/base/root';
import { LanguageService } from '@spartacus/core';
import { formatMoney } from '../retail-variant';
import { RetailThemeService } from '../services/retail-theme.service';

/**
 * CMSFlexComponent `RetailFreeShippingBarComponent` (basket): how much is left to free delivery,
 * from the cart's subtotal and the `freeShipping` theme token. The threshold is a display value;
 * the delivery cost itself comes from the store's delivery modes and promotions.
 */
@Component({
  selector: 'retail-free-shipping-bar',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '[class.is-reached]': 'view()?.reached', '[hidden]': '!view()' },
  template: `
    @if (view(); as view) {
      <p>
        @if (view.reached) {
          <b>You've got free delivery!</b>
        } @else {
          Spend <b>{{ view.left }}</b> more for <b>free delivery</b>
        }
      </p>
      <div
        class="retail-free__bar"
        role="progressbar"
        aria-label="Progress to free delivery"
        aria-valuemin="0"
        aria-valuemax="100"
        [attr.aria-valuenow]="view.percent"
      >
        <span [style.width.%]="view.percent"></span>
      </div>
    }
  `,
})
export class RetailFreeShippingBarComponent {
  private readonly theme = inject(RetailThemeService).theme;
  private readonly cart = toSignal(inject(ActiveCartFacade).getActive());
  private readonly lang = toSignal(inject(LanguageService).getActive(), { initialValue: 'en' });

  readonly view = computed(() => {
    const threshold = this.theme().freeShipping;
    const cart = this.cart();
    if (!threshold || !cart?.totalItems) {
      return null;
    }
    const subtotal = cart.subTotal?.value ?? 0;
    const currency = cart.subTotal?.currencyIso ?? this.theme().currency;
    const left = Math.max(0, threshold - subtotal);
    return {
      reached: left <= 0,
      left: formatMoney(left, currency, this.lang(), true),
      percent: Math.min(100, Math.round((subtotal / threshold) * 100)),
    };
  });
}
