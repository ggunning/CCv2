import { DOCUMENT } from '@angular/common';
import { Injectable, inject, signal } from '@angular/core';

export interface RetailTheme {
  accent: string;
  sale: string;
  deal: string;
  /** Order value for free delivery, in the currency below; 0 = no free-delivery bar. */
  freeShipping: number;
  /** ISO code the threshold is in ('' when the CMS wrote '-'). */
  currency: string;
  /** When the deal of the day ends: 'midnight' or a local time 'HH:MM'. */
  dealEnds: string;
}

const COLOUR = /^#[0-9a-f]{6}$/i;
const COLOURS = ['accent', 'sale', 'deal'] as const;

/**
 * The theme tokens of the site, from the paragraph with the style class `retail-theme`
 * (`accent:#rrggbb sale:#rrggbb deal:#rrggbb freeShipping:<n> currency:<iso> dealEnds:midnight`):
 * the colours become CSS variables on <html> (--retail-accent, --retail-sale, --retail-deal), the
 * rest is read by the free-delivery bar and the deal countdown. Change them in the CMS, no rebuild.
 */
@Injectable({ providedIn: 'root' })
export class RetailThemeService {
  private readonly document = inject(DOCUMENT);

  readonly theme = signal<RetailTheme>({
    accent: '',
    sale: '',
    deal: '',
    freeShipping: 0,
    currency: '',
    dealEnds: 'midnight',
  });

  /** Reads the token text (tags are ignored); server-side too, so the first paint has the colours. */
  apply(tokens: string): void {
    const values: Record<string, string> = {};
    for (const pair of tokens.replace(/<[^>]*>/g, ' ').split(/\s+/)) {
      const at = pair.indexOf(':');
      if (at > 0) {
        values[pair.slice(0, at)] = pair.slice(at + 1);
      }
    }
    const root = this.document.documentElement;
    for (const name of COLOURS) {
      if (COLOUR.test(values[name] ?? '')) {
        root.style.setProperty(`--retail-${name}`, values[name]);
      }
    }
    const threshold = Number.parseFloat(values['freeShipping'] ?? '');
    const currency = (values['currency'] ?? '').toUpperCase();
    this.theme.set({
      accent: COLOUR.test(values['accent'] ?? '') ? values['accent'] : '',
      sale: COLOUR.test(values['sale'] ?? '') ? values['sale'] : '',
      deal: COLOUR.test(values['deal'] ?? '') ? values['deal'] : '',
      freeShipping: Number.isFinite(threshold) && threshold > 0 ? threshold : 0,
      currency: /^[A-Z]{3}$/.test(currency) ? currency : '',
      dealEnds: values['dealEnds'] || 'midnight',
    });
  }

  /** The next end of the deal after `now`: local midnight, or today's/tomorrow's 'HH:MM'. */
  dealEnd(now: Date): Date {
    const end = new Date(now);
    const time = /^(\d{1,2}):(\d{2})$/.exec(this.theme().dealEnds);
    if (time) {
      end.setHours(Number(time[1]), Number(time[2]), 0, 0);
      if (end <= now) {
        end.setDate(end.getDate() + 1);
      }
    } else {
      end.setHours(24, 0, 0, 0);
    }
    return end;
  }
}
