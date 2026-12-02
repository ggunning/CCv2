# retailstore

A Spartacus storefront in the style of the big retailers ("Retail"): dense and white, a promo
bar, a department mega menu, "my store" in the header, a hero carousel, department circles, deal
of the day with a countdown, many product shelves with was/now prices, a free-delivery bar in the
basket, click & collect, store finder, coupons, stock alerts, saved carts, support tickets and
reorder. It is an extra next to the other apps in this folder and changes none of them.

It renders sites whose CMS uses the Retail page templates. CommerceCommander creates such a site
for an existing store (wizard *Retail storefront*, `commander/services/retail.py`): a second site
`<store>-retail` with its own content catalog on the same base store, so products, prices, stock
and checkout are shared. The contract between the CMS and this app (templates, slots, the app's
own components, style classes, theme tokens, feature libraries) is in
`docs/RETAIL_STOREFRONT.md` of CommerceCommander; its `tests/test_retail.py` checks
`retail-layout.config.ts` and `retail.module.ts` here.

Like `pulsestore` and `dynamicb2cstore` it has no fixed site: the site comes from the URL path
(`/<site>/...`), so a new Retail site needs no rebuild. Sign-in uses the per-site client
`mobile_android_public_<site>` (redirect `<origin>/<site>`); SmartEdit opens `/<site>/cx-preview`.

## Where things are

| | |
|---|---|
| `src/app/retail/retail-layout.config.ts` | which slots each Retail page template shows (header, mega menu, footer sections; desktop and phone) |
| `src/app/retail/retail.module.ts` | maps the CMS types to the app's components, the OCC scopes, save for later, the basket layout handler |
| `src/app/retail/components/` | the six app components (my store, listing header, product title, delivery promise, recently viewed, free-delivery bar); banner (hero carousel, department, deal, campaign, brand, logo), paragraph (theme, promo bar, newsletter, the rest by style class), shelves, product card, product list, product price, specs tab |
| `src/app/retail/services/` | theme tokens, was price / badge (classification), recently viewed, grid/list |
| `src/app/retail/retail-cart-layout.handler.ts` | the basket shows either the items or `RetailCartEmpty` |
| `src/styles/retail/` | the look: tokens, controls, chrome (header, menu, footer), home, shop, flows |
| `src/app/spartacus/` | Spartacus set-up, as in `pulsestore` plus saved cart, pickup in store, store finder, customer ticketing and PDF invoices |

### Theme tokens

A paragraph with the style class `retail-theme` holds
`accent:#rrggbb sale:#rrggbb deal:#rrggbb freeShipping:<n> currency:<iso> dealEnds:midnight`.
The colours become `--retail-accent`, `--retail-sale`, `--retail-deal` on `<html>`; the threshold
feeds the basket's free-delivery bar, `dealEnds` (`midnight` or `HH:MM`) the deal countdown.
Change them in the CMS, no rebuild.

### Was prices and badges

A product with a classification class `retailPricing` whose features end in `.wasprice`
(number, e.g. `129.99`) and `.badge` (text, e.g. `Bestseller`) shows the was price struck
through, the savings and the badge (cards and product page). Search results carry no
classifications, so each card loads them with the OCC product scope `retailPrice`
(`products/{code}?fields=code,price(FULL),manufacturer,averageRating,numberOfReviews,classifications`,
browser only). The specifications tab leaves that class out. Products without it just show their
price.

## Run it locally

The dev server forwards `/occ`, `/medias` and `/authorizationserver` to a Commerce system
(`proxy.conf.mjs`), so no CORS set-up is needed.

```
echo https://api.<environment domain> > .occ-target
npm install
npm start
```

Open `http://localhost:4200/retail-spa/` (or `http://localhost:4200/<store>-retail/`).

## Deploy

The app is listed in `../manifest.json`. After a build and deployment, add a JS Storefront
endpoint in the Cloud Portal whose host starts with `retailstore.`; CCv2 routes it to this app.
`DEFAULT_SITE` (environment variable) is the site the bare host redirects to (default `retail-spa`, the sample store).
