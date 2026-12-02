import { Classification, Product } from '@spartacus/core';

/**
 * Was prices and badges come from the product's classification: a class with the code
 * `retailPricing` whose features end in `.wasprice` (a number, e.g. "129.99") and `.badge`
 * (text, e.g. "Bestseller"). Products without that class just show their price (so a Retail
 * site cloned from another store looks right without the data).
 *
 * Search results and carousels carry no classifications, so each product card loads them with
 * the OCC product scope below (RetailModule adds it: backend.occ.endpoints.product.retailPrice).
 */
export const RETAIL_PRICE_SCOPE = 'retailPrice';
export const RETAIL_PRICE_ENDPOINT =
  'products/${productCode}?fields=code,price(FULL),manufacturer,averageRating,numberOfReviews,classifications';

/** The classification class that holds the was price and the badge; the product specs tab hides it. */
export const RETAIL_PRICING_CLASS = 'retailpricing';

export interface RetailPricing {
  /** The earlier price, when it is above today's price. */
  was?: number;
  /** was - price, when positive. */
  savings?: number;
  /** savings in percent of the was price, rounded. */
  percent?: number;
  badge?: string;
}

export function isRetailPricingClass(classification: Classification | undefined): boolean {
  return (classification?.code ?? '').toLowerCase().endsWith(RETAIL_PRICING_CLASS);
}

function featureValue(classifications: Classification[], suffix: string): string | undefined {
  for (const classification of classifications) {
    for (const feature of classification.features ?? []) {
      if ((feature.code ?? '').toLowerCase().endsWith(suffix)) {
        const value = feature.featureValues?.[0]?.value?.trim();
        if (value) {
          return value;
        }
      }
    }
  }
  return undefined;
}

/** "129.99", "1,299.99", "129,99" -> a number. */
function parseAmount(text: string): number {
  const digits = text.replace(/[^0-9.,]/g, '');
  const normal = digits.includes('.') ? digits.replace(/,/g, '') : digits.replace(',', '.');
  return Number.parseFloat(normal);
}

/** Was price, savings and badge of a product (`price` from search, `extras` from the retailPrice scope). */
export function retailPricing(price: Product['price'] | undefined, extras: Product | undefined): RetailPricing {
  const classifications = extras?.classifications ?? [];
  if (!classifications.length) {
    return {};
  }
  // the retailPricing class first; a feature with the suffix in another class counts as well
  const ordered = [
    ...classifications.filter(isRetailPricingClass),
    ...classifications.filter((c) => !isRetailPricingClass(c)),
  ];
  const badge = featureValue(ordered, '.badge');
  const wasText = featureValue(ordered, '.wasprice');
  const was = wasText ? parseAmount(wasText) : NaN;
  const now = price?.value ?? extras?.price?.value;
  if (!Number.isFinite(was) || now === undefined || was <= now) {
    return { badge };
  }
  const savings = Math.round((was - now) * 100) / 100;
  return { was, savings, percent: Math.round((savings / was) * 100), badge };
}
