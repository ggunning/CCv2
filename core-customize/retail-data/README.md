# Retail sample store

The **Retail** store type: a B2C shop in the style of the big retailers (department stores, electronics
chains), built for range, deals and click & collect. Two halves that belong together:

| | |
|---|---|
| **Data** (this folder) | the sample store `retail`: site `retail-spa`, content catalog `retail-spaContentCatalog`, product catalog `retailProductCatalog`, search `retailIndex`, promotion group `retailPromoGrp` |
| **App** | `js-storefront/retailstore`: renders any site whose CMS uses the Retail templates, at `https://retailstore.<environment domain>/<site>/` |

The app contract (templates and slots, the app's own components, style classes, theme tokens) is
CommerceCommander's `docs/RETAIL_STOREFRONT.md`, checked by its `tests/test_retail.py`. CommerceCommander
offers `retail-spaContentCatalog` as a store type to clone from ("Copy pages from"); it does not change this store.

## What the sample store has

| | |
|---|---|
| Departments | Cameras, Video & optics, Photo accessories, Batteries & chargers, Memory cards, Power tools, Hand tools (24 sub-departments under root `1`) |
| Products | 244, copied from the electronics and powertools samples: all their pictures and formats (own Media), English and German texts, specs (classification features), 28 brands under `brands` |
| Prices | EUR, gross (German VAT): sample USD x 0.93, ending in .99. **Was price** on about a third (and the 12 dearest): classification class `retailPricing` (RetailClassification/1.0), features `wasPrice` and `badge` (Bestseller, New, Online only), which the app shows on its product cards |
| Stock | online warehouse `retail_online` 0-300 (about 1 in 20 sold out, for stock alerts); 9 stores 0-12 each |
| Stores | 9 points of service (Berlin, Hamburg, München, Köln, Frankfurt, Stuttgart, Düsseldorf, Leipzig, Walldorf) with opening hours, Christmas hours, click & collect (`BUY_AND_COLLECT`, delivery mode `pickup`) |
| Delivery | Standard 4.95 EUR, **free from 50 EUR** (threshold of the delivery mode), Express 9.95 EUR, click & collect free |
| Promotions | 15 % off Power tools; memory cards 3 for 2; 10 EUR off over 250 EUR; "spend X more for free delivery"; **flash sale** (timed access / flash buy `RETAIL-FLASH`: 30 % off the Sony D-SLR 478828 for 30 days from the first run, max 2 per order) |
| Coupons | customer coupons to claim (`/my-account/coupon/claim/<code>`): `RETAIL-WELCOME10`, `RETAIL-5OFF50`, `RETAIL-CAMERA25` |
| Reviews, references | the sample reviews (about 2,000), made-up ones for the tools; accessories, similar and cross-selling references |
| Search | `retailIndex`, a copy of `electronicsIndex`: category, brand, price, rating, stock, "available in stores" and spec facets, 6 sorts |

## Scripts, in run order

LandscapeCommander runs them on any environment, skips what is there and checks the result:

    python main.py retail status --env d1        # read-only; --env repeatable, default d1 d2 d3
    python main.py retail run --env d1 --dry-run
    python main.py retail run --env d1

| Step | Script | What |
|---|---|---|
| catalog | `01_catalog.impex` | catalog, departments, `brands` root, classification `retailPricing` |
| store | `03_store.impex` | store `retail`, warehouses, 9 stores, opening hours, delivery modes |
| products | `02_products.groovy` | the product copy; run until it prints DONE (25 products per run), then the references |
| content | `04_content.impex` | the Retail CMS (generated, see below) into `retail-spaContentCatalog:Staged` |
| artwork | `04b_content_media.groovy` | logo and hero SVGs (generated with 04) |
| pages | `09_content_extras.impex` | coupon claim links on My coupons and Deals |
| site | `06_site.impex` | site `retail-spa`, consent templates |
| solr | `05_solr.groovy` | `retailIndex` (copy of `electronicsIndex`), store -> index |
| sitesetup | `../casi-data/14_site_setup.groovy` with the Retail values | tax groups, catalog rights, product sync job, index cron jobs, promotion group |
| sync | `07_sync.groovy` | Staged -> Online for both catalogs (rounds: prepare, start, wait) |
| index | `05_solr.groovy` with `INDEX = true` | full index |
| promotions | `08_promotions.groovy` | rules, coupons, flash sale; compiled and published |
| signin | `../sodastream-data/01_storefront_signin_and_smartedit.groovy` | client `mobile_android_public_retail-spa` for this environment's hosts, SmartEdit preview on `retailstore` |
| smoke | (LandscapeCommander `retail/occ_smoke.py`) | over the shop API like the app: search, was price, stores, a delivery + click & collect cart, the promotions, delivery modes; stops before payment |

The CMS (`04_content.impex`, `04b_content_media.groovy`) is **generated** by LandscapeCommander
`python -m retail.gen_cms --env d1` from CommerceCommander's `commander/services/retail.py`, the same generator as
CommerceCommander's Retail wizard, so the sample site and the wizard's sites meet the same app contract. Change
the generator, then generate again; don't edit the generated files.

## A site cloned from it

A store whose content catalog gets the pages of `retail-spaContentCatalog` (CommerceCommander, "Copy pages from")
renders on the retailstore app when its site has:

- a URL pattern for the path, `(?i)^https?://[^/]+/<site>(|/.*|\?.*|#.*)$` (the app takes the site from the path);
- the sign-in client `mobile_android_public_<site>` with the redirect URIs `https://retailstore.<domain>/<site>` (and
  `/oauth-callback`), as the sign-in script writes for every `-spa` site;
- SmartEdit preview `https://retailstore.<domain>/<site>/cx-preview`;
- its own search index, like any store (the Retail look does not depend on the index; the category and brand
  facets need the root categories `1` and `brands` only when the index is a copy of `electronicsIndex`).

Product shelves, department circles, brand tiles and the menu of the copied pages point at Retail products and
categories (codes of `retailProductCatalog`): the clone has to re-point them to the store's own. The was prices and badges appear only where the store's
products have the `retailPricing` class; otherwise the cards show the price alone.

## Gotchas

- The electronics sample prices are **code-based** price rows (`PriceRow.productId`): `product.europe1Prices` of
  a Retail copy with the same code returns them too. Delete price rows by `{product}` only, never through
  `europe1Prices` (an early run of 02 deleted the electronics sample prices on d1 this way; they were restored from
  `/electronicsstore/import/sampledata/productCatalogs/electronicsProductCatalog/products-prices.impex`).
- A catalog sync started in the HAC run that created its cron job is aborted, and a synchronous sync inside a HAC
  run deadlocks with its own workers (they wait for the run's uncommitted rows) and outlasts the HAC proxy (502):
  07 prepares, starts in the background and waits in separate runs. Never run a sync or a rule publish
  synchronously from HAC.
- Promotions need the product catalog mapped to the rule engine (`CatalogVersionToRuleEngineContextMapping`,
  in 01); without it no rule fires. Publish rules as Backoffice does, with a compile-and-publish cron job started in
  a later run than the one that saved the rules; a blocking publish inside a HAC run deadlocks with the rule engine.
  A changed published rule gets a new version (same code): always edit the newest.
- The copied price facet has USD and JPY ranges only; 05 adds `retailPriceRangeEUR` (else every product fails to
  index: "No range found for property price").
- The store's `catalogs` must list the classification systems of its products, or OCC returns no specs and no was
  price.
- The Solr config must be saved as one graph with its type, properties, sorts and queries set on the in-memory
  models (the validator reads them); index in a later run.
