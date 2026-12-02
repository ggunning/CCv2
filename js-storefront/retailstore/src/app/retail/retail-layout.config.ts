import { LayoutConfig } from '@spartacus/storefront';

/**
 * Layouts for the Retail page templates (created by CommerceCommander's "Retail storefront" wizard,
 * commander/services/retail.py; contract in docs/RETAIL_STOREFRONT.md). The names are the
 * PageTemplate uids and slot positions of that CMS: change them in both places.
 * tests/test_retail.py (CommerceCommander) reads this file: each template block ends with its
 * `slots` list, which holds only the template's own slots, in the order of the CMS.
 *
 * The shared slots every template has are placed by the three sections at the top, in the
 * header/footer order of the contract: RetailTheme, RetailPromoBar, PreHeader, SiteLogo,
 * SearchBox, RetailMyStore, SiteLogin, HeaderLinks, MiniCart, NavigationBar, RetailQuickLinks,
 * SiteContext, BottomHeaderSlot, RetailServiceBar, Footer.
 *  - HeaderLinks (the account menu) is drawn by the sign-in component itself once the shopper is
 *    signed in (cx-login renders that slot), so no section lists it;
 *  - BottomHeaderSlot (breadcrumb) is drawn by the storefront shell under the header.
 * Desktop (lg and up) has a three-row header (promo bar; logo, search, store, account, cart; the
 * department menu with the quick links); smaller screens get logo, search and cart, and the rest
 * in the hamburger drawer.
 */
const header = {
  lg: {
    slots: [
      'RetailTheme',
      'RetailPromoBar',
      'SiteLogo',
      'SearchBox',
      'RetailMyStore',
      'SiteLogin',
      'MiniCart',
      'NavigationBar',
      'RetailQuickLinks',
      'SiteContext',
    ],
  },
  slots: ['RetailTheme', 'RetailPromoBar', 'PreHeader', 'SiteLogo', 'SearchBox', 'MiniCart'],
};

/** Checkout: the logo and the cart only (the theme stays: it carries the colours). */
const quiet = {
  header: {
    lg: { slots: ['RetailTheme', 'SiteLogo', 'MiniCart'] },
    slots: ['RetailTheme', 'SiteLogo', 'MiniCart'],
  },
  navigation: { lg: { slots: [] }, slots: [] },
  footer: { slots: ['Footer'] },
};

export const retailLayoutConfig: LayoutConfig = {
  layoutSlots: {
    header,
    navigation: {
      lg: { slots: [] },
      slots: ['SiteLogin', 'RetailMyStore', 'NavigationBar', 'RetailQuickLinks', 'SiteContext'],
    },
    footer: {
      slots: ['RetailServiceBar', 'Footer'],
    },
    RetailHomeTemplate: {
      pageFold: 'RetailDeals',
      slots: [
        'RetailHero',
        'RetailDepartments',
        'RetailDeals',
        'RetailShelfA',
        'RetailCampaigns',
        'RetailShelfB',
        'RetailBrands',
        'RetailShelfC',
        'RetailRecent',
        'RetailNewsletter',
      ],
    },
    RetailListingTemplate: {
      slots: ['RetailListingHeader', 'RetailFacets', 'RetailResults', 'RetailListingBottom'],
    },
    RetailProductTemplate: {
      pageFold: 'RetailProductTabs',
      slots: [
        'RetailGallery',
        'RetailBuyBox',
        'RetailFulfilment',
        'RetailProductTabs',
        'RetailCrossSell',
        'RetailRecent',
      ],
    },
    RetailCartTemplate: {
      slots: [
        'RetailFreeShipping',
        'RetailCartItems',
        'RetailCartSummary',
        'RetailCartSuggestions',
        'RetailCartEmpty',
      ],
    },
    RetailAuthTemplate: {
      slots: ['RetailAuthMain', 'RetailAuthSide'],
    },
    RetailAccountTemplate: {
      slots: ['RetailAccountNav', 'BodyContent'],
    },
    RetailCheckoutTemplate: {
      ...quiet,
      slots: ['BodyContent', 'SideContent'],
    },
    RetailContentTemplate: {
      slots: ['RetailContentHero', 'BodyContent'],
    },
    RetailLandingTemplate: {
      slots: ['RetailContentHero', 'RetailLandingTiles', 'BodyContent'],
    },
  },
};
