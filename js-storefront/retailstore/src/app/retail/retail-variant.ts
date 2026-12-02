import { CmsComponent } from '@spartacus/core';

/**
 * Retail reuses the standard CMS types (banner, paragraph, product carousel...) and tells its
 * variants apart by the component's style classes: a BannerComponent with `retail-hero` is a
 * slide of the home page carousel, one with `retail-department` a department circle. An editor
 * picks the look in SmartEdit the same way.
 */
export function retailVariant<T extends string>(
  data: CmsComponent | undefined,
  variants: readonly T[],
  fallback: T,
): T {
  const classes = ` ${data?.styleClasses ?? ''} `;
  return variants.find((v) => classes.includes(` retail-${v} `)) ?? fallback;
}

/** The component's style classes, to put on its host element. */
export function styleClasses(data: CmsComponent | undefined): string[] {
  return (data?.styleClasses ?? '').split(/\s+/).filter(Boolean);
}

/** `Some text [[Button label]]` -> the text and the label. */
export function splitCallToAction(html: string | undefined): { html: string; cta: string } {
  const text = html ?? '';
  const match = /\[\[([^\]]{1,40})\]\]/.exec(text);
  return match
    ? { html: text.replace(match[0], '').trim(), cta: match[1].trim() }
    : { html: text, cta: '' };
}

/** `<small>Eyebrow</small><p>Text</p>` -> the eyebrow text and the rest of the HTML. */
export function splitEyebrow(html: string): { eyebrow: string; html: string } {
  const match = /<small>([\s\S]*?)<\/small>/i.exec(html);
  return match
    ? { eyebrow: match[1].replace(/<[^>]*>/g, '').trim(), html: html.replace(match[0], '').trim() }
    : { eyebrow: '', html };
}

/**
 * Formats an amount like the shop's own prices (the shopper's language, the price's currency).
 * `compact` drops the cents of whole amounts ("Save $20", "free delivery over $50").
 */
export function formatMoney(
  value: number,
  currency: string | undefined,
  lang: string | undefined,
  compact = false,
): string {
  const locale = (lang || 'en').replace('_', '-');
  const digits = compact && Number.isInteger(Math.round(value * 100) / 100) ? 0 : undefined;
  try {
    return new Intl.NumberFormat(locale, {
      style: 'currency',
      currency: currency || 'USD',
      ...(digits === 0 ? { minimumFractionDigits: 0, maximumFractionDigits: 0 } : {}),
    }).format(value);
  } catch {
    return (currency ? currency + ' ' : '') + value.toFixed(2);
  }
}
