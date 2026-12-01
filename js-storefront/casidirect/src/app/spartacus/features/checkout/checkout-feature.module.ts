import { NgModule } from '@angular/core';
import {
  checkoutTranslationChunksConfig,
  checkoutTranslationsEn,
} from '@spartacus/checkout/base/assets';
import { CHECKOUT_FEATURE, CheckoutConfig, CheckoutRootModule } from '@spartacus/checkout/base/root';
import { CmsConfig, I18nConfig, provideConfig } from '@spartacus/core';

@NgModule({
  declarations: [],
  imports: [CheckoutRootModule],
  providers: [
    // CASI Direct: consumers may buy without an account (CMS page /checkout-login has "Checkout as guest");
    // the order goes to S/4 on the one-time customer, and the confirmation page offers to keep an account.
    provideConfig(<CheckoutConfig>{ checkout: { guest: true } }),
    provideConfig(<CmsConfig>{
      featureModules: {
        [CHECKOUT_FEATURE]: {
          module: () => import('@spartacus/checkout/base').then((m) => m.CheckoutModule),
        },
      },
    }),
    provideConfig(<I18nConfig>{
      i18n: {
        resources: { en: checkoutTranslationsEn },
        chunks: checkoutTranslationChunksConfig,
      },
    }),
  ],
})
export class CheckoutFeatureModule {}
