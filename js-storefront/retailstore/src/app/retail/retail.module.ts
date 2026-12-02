import { NgModule } from '@angular/core';
import { CartConfig } from '@spartacus/cart/base/root';
import { CmsConfig, OccConfig, provideConfig } from '@spartacus/core';
import {
  OutletPosition,
  PAGE_LAYOUT_HANDLER,
  ProductDetailOutlets,
  provideOutlet,
} from '@spartacus/storefront';
import { RETAIL_TILE_ENDPOINT, RETAIL_TILE_SCOPE, RetailBannerComponent } from './components/retail-banner.component';
import { RetailFreeShippingBarComponent } from './components/retail-free-shipping-bar.component';
import { RetailListingHeaderComponent, RetailProductListComponent } from './components/retail-listing.component';
import { RetailParagraphComponent } from './components/retail-paragraph.component';
import { RetailPdpPriceComponent } from './components/retail-pdp-price.component';
import { RetailProductSpecsComponent } from './components/retail-product-specs.component';
import { RetailProductTitleComponent } from './components/retail-product-title.component';
import { RetailRecentlyViewedComponent } from './components/retail-recently-viewed.component';
import {
  RETAIL_CARD_ENDPOINT,
  RETAIL_CARD_SCOPE,
  RetailReferencesComponent,
  RetailShelfComponent,
} from './components/retail-shelf.component';
import { RetailDeliveryPromiseComponent, RetailMyStoreComponent } from './components/retail-store.component';
import { RetailCartLayoutHandler } from './retail-cart-layout.handler';
import { retailLayoutConfig } from './retail-layout.config';
import { RETAIL_PRICE_ENDPOINT, RETAIL_PRICE_SCOPE } from './services/retail-pricing';

/**
 * Everything that makes this app "Retail" rather than the standard storefront:
 *  - layouts for the Retail page templates (retail-layout.config.ts);
 *  - the six components of the app itself (CMSFlexComponent flexTypes, contract in
 *    docs/RETAIL_STOREFRONT.md of CommerceCommander);
 *  - its own look for banners, paragraphs, product shelves and the product list (all chosen by
 *    style class; everything else, from search to checkout, is the standard Spartacus component,
 *    restyled in src/styles/retail);
 *  - the basket's items-or-empty switch, save for later, and the OCC scopes the cards use.
 *
 * Import it after the Spartacus feature modules: later configuration wins.
 */
@NgModule({
  providers: [
    provideConfig(retailLayoutConfig),
    provideConfig(<CmsConfig>{
      cmsComponents: {
        // the app's own components
        RetailMyStoreComponent: { component: RetailMyStoreComponent },
        RetailListingHeaderComponent: { component: RetailListingHeaderComponent },
        RetailProductTitleComponent: { component: RetailProductTitleComponent },
        RetailDeliveryPromiseComponent: { component: RetailDeliveryPromiseComponent },
        RetailRecentlyViewedComponent: { component: RetailRecentlyViewedComponent },
        RetailFreeShippingBarComponent: { component: RetailFreeShippingBarComponent },
        // standard CMS types in the Retail looks (variants by style class)
        BannerComponent: { component: RetailBannerComponent },
        SimpleBannerComponent: { component: RetailBannerComponent },
        SimpleResponsiveBannerComponent: { component: RetailBannerComponent },
        CMSParagraphComponent: { component: RetailParagraphComponent },
        ProductCarouselComponent: { component: RetailShelfComponent },
        ProductReferencesComponent: { component: RetailReferencesComponent },
        CMSProductListComponent: { component: RetailProductListComponent },
        ProductGridComponent: { component: RetailProductListComponent },
        SearchResultsListComponent: { component: RetailProductListComponent },
        ProductSpecsTabComponent: { component: RetailProductSpecsComponent },
      },
    }),
    // the price on the product page, with was price and savings
    provideOutlet({
      id: ProductDetailOutlets.PRICE,
      component: RetailPdpPriceComponent,
      position: OutletPosition.REPLACE,
    }),
    provideConfig(<OccConfig>{
      backend: {
        occ: {
          endpoints: {
            // per card: brand, reviews and the retailPricing classification (was price, badge)
            product: { [RETAIL_PRICE_SCOPE]: RETAIL_PRICE_ENDPOINT },
            // shelves: products by code with what a card shows
            productSearch: { [RETAIL_CARD_SCOPE]: RETAIL_CARD_ENDPOINT },
            // department circles without a picture: a product picture of the category
            productSearchByCategory: { [RETAIL_TILE_SCOPE]: RETAIL_TILE_ENDPOINT },
          },
        },
      },
    }),
    // save for later in the basket (SaveForLaterComponent; backend: selective cart)
    provideConfig(<CartConfig>{
      cart: { selectiveCart: { enabled: true } },
    }),
    { provide: PAGE_LAYOUT_HANDLER, useExisting: RetailCartLayoutHandler, multi: true },
  ],
})
export class RetailModule {}
