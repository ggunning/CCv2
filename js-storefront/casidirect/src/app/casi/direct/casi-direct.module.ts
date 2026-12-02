import { NgModule } from '@angular/core';
import { AuthGuard, CmsConfig, OccConfig, provideConfig } from '@spartacus/core';
import { OutletPosition, provideOutlet } from '@spartacus/storefront';
import { CasiAccountLinkComponent } from './account-link.component';
import { CasiCartTimerComponent } from './cart-timer.component';
import { CasiEngagementTrackerComponent } from './engagement-tracker.component';
import { CasiGuestNewsletterComponent } from './guest-newsletter.component';
import { CasiNewsletterConfirmComponent } from './newsletter-confirm.component';
import { CasiMyProductsComponent } from './my-products.component';
import { CasiMyWalletComponent } from './my-wallet.component';
import { CasiNewsletterSignupComponent } from './newsletter-signup.component';
import { CasiRegisterProductComponent } from './register-product.component';

/**
 * CASI Direct (the consumer shop) on top of plain Spartacus B2C, through casiserviceocc's endpoints:
 *  - newsletter without an account, double opt-in: the sign-up box (CMS flex component
 *    "CasiNewsletterSignupComponent", in the footer) and the page the mail links to (/newsletter/confirm and
 *    /newsletter/unsubscribe, CMS flex component "CasiNewsletterConfirmComponent"); both are set up by
 *    core-customize/casi-data/21_casidirect_content.groovy;
 *  - order confirmation of a guest: "send me the newsletter" next to Spartacus' own "create an account";
 *  - once someone is signed in, their accounts in S/4HANA and Sales and Service Cloud are checked and set up if
 *    missing (a guest who just kept their account, or a registration whose set-up failed);
 *  - product registration: My Account > My products (/my-account/products, CMS flex component
 *    "CasiMyProductsComponent") and the page the QR code in the box points to (/register, "CasiRegisterProductComponent"),
 *    both set up by 21_casidirect_content.groovy; registered kits live in Sales and Service Cloud;
 *  - SAP Engagement Cloud: what a signed-in shopper looks at and puts in the cart is reported as engagement
 *    events (invisible tracker), and a small line below the cart's items shows the abandoned-cart clock (60 seconds here).
 *    Orders and abandoned carts themselves are reported by Commerce;
 *  - loyalty: My Account > My wallet (/my-account/wallet, CMS flex component "CasiMyWalletComponent", set up by
 *    25_casidirect_loyalty.groovy): the consumer's wallet in SAP Customer Loyalty Management. The wallet itself is
 *    created by Commerce when someone registers; the page shows the parts the shop's feature list names.
 */
@NgModule({
  providers: [
    provideOutlet({ id: 'cx-header', position: OutletPosition.AFTER, component: CasiAccountLinkComponent }),
    provideOutlet({ id: 'cx-header', position: OutletPosition.AFTER, component: CasiEngagementTrackerComponent }),
    provideOutlet({ id: 'CartComponent', position: OutletPosition.AFTER, component: CasiCartTimerComponent }),
    provideOutlet({
      id: 'OrderConfirmationThankMessageComponent',
      position: OutletPosition.AFTER,
      component: CasiGuestNewsletterComponent,
    }),
    provideConfig(<CmsConfig>{
      cmsComponents: {
        CasiNewsletterSignupComponent: { component: CasiNewsletterSignupComponent },
        CasiNewsletterConfirmComponent: { component: CasiNewsletterConfirmComponent },
        CasiMyProductsComponent: { component: CasiMyProductsComponent, guards: [AuthGuard] },
        CasiRegisterProductComponent: { component: CasiRegisterProductComponent },
        CasiMyWalletComponent: { component: CasiMyWalletComponent, guards: [AuthGuard] },
      },
    }),
    provideConfig(<OccConfig>{
      backend: {
        occ: {
          endpoints: {
            casiNewsletter: 'newsletter',
            casiNewsletterConfirm: 'newsletter/confirm',
            casiNewsletterUnsubscribe: 'newsletter/unsubscribe',
            casiAccount: 'users/${userId}/casiaccount',
            casiProducts: 'users/${userId}/casiproducts',
            casiProductPlan: 'users/${userId}/casiproducts/${serial}/plan',
            casiLoyalty: 'users/${userId}/casiloyalty',
            casiEngagement: 'users/${userId}/casiengagement',
            casiEngagementCart: 'users/${userId}/casiengagement/carts/${cartId}',
          },
        },
      },
    }),
  ],
})
export class CasiDirectModule {}
