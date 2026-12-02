import { AsyncPipe, isPlatformBrowser } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  NgZone,
  PLATFORM_ID,
  Renderer2,
  inject,
  signal,
} from '@angular/core';
import { DomSanitizer, SafeHtml } from '@angular/platform-browser';
import { CmsBannerComponent, Product, ProductSearchByCategoryService } from '@spartacus/core';
import { CmsComponentData, GenericLinkModule, MediaContainer, MediaModule } from '@spartacus/storefront';
import { Observable, of } from 'rxjs';
import { catchError, filter, map, startWith, switchMap, tap } from 'rxjs/operators';
import { retailVariant, splitCallToAction, splitEyebrow, styleClasses } from '../retail-variant';
import { RetailThemeService } from '../services/retail-theme.service';
import { HeroCarousel } from './hero-carousel';

type Kind = 'hero' | 'department' | 'deal' | 'campaign' | 'brand' | 'logo' | 'plain';
interface View {
  kind: Kind;
  headline: string;
  eyebrow: string;
  html: SafeHtml;
  cta: string;
  url: string;
  media: MediaContainer | undefined;
  /** Department without a picture: products of its category, whose pictures stand in. */
  products: Product[];
}

const KINDS: readonly Kind[] = ['hero', 'department', 'deal', 'campaign', 'brand', 'logo'];
/** The scope added in RetailModule: three products of a category, with pictures. */
export const RETAIL_TILE_SCOPE = 'retailTile';
export const RETAIL_TILE_ENDPOINT =
  'categories/${categoryCode}/products?fields=products(code,name,images(DEFAULT))&pageSize=4';

/**
 * BannerComponent / SimpleBannerComponent in the Retail looks. All read the same fields:
 * headline, content (HTML: a `small` element is the eyebrow, `[[Label]]` the button), link, media.
 *
 *  - `retail-hero` (+ `-sale` / `-new` / `-pickup` colour schemes): a slide; all hero banners of a
 *    slot form one carousel (HeroCarousel);
 *  - `retail-department`: a round department picture; without media the pictures of the
 *    category's products (link /c/<code>) stand in;
 *  - `retail-deal`: the deal-of-the-day header with a countdown to `dealEnds` (theme token);
 *  - `retail-campaign` (+ `retail-campaign-members`): a campaign tile;
 *  - `retail-brand`: a brand tile, the name as text;
 *  - `retail-logo`: the site logo;
 *  - no class: picture with optional headline and text, linked.
 */
@Component({
  selector: 'retail-banner',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AsyncPipe, GenericLinkModule, MediaModule],
  template: `
    @if (view$ | async; as view) {
      @switch (view.kind) {
        @case ('hero') {
          <div class="retail-hero__slide">
            <div class="retail-hero__copy">
              @if (view.eyebrow) {
                <small class="retail-eyebrow">{{ view.eyebrow }}</small>
              }
              <h2 class="retail-hero__title">{{ view.headline }}</h2>
              <div class="retail-rich" [innerHTML]="view.html"></div>
              @if (view.url) {
                <cx-generic-link [url]="view.url" class="retail-btn retail-btn--big">
                  {{ view.cta || 'Shop now' }}
                </cx-generic-link>
              }
            </div>
            <div class="retail-hero__art">
              @if (view.media) {
                <cx-media [container]="view.media" [alt]="''"></cx-media>
              }
            </div>
          </div>
        }
        @case ('department') {
          <cx-generic-link [url]="view.url || '/'" class="retail-dept__link">
            <span class="retail-dept__circle">
              @if (view.media) {
                <cx-media [container]="view.media" [alt]="''"></cx-media>
              } @else if (view.products.length) {
                <cx-media [container]="view.products[0].images?.['PRIMARY']" format="product" [alt]="''"></cx-media>
              } @else {
                <span class="retail-dept__initial" aria-hidden="true">{{ view.headline.charAt(0) }}</span>
              }
            </span>
            <span class="retail-dept__name">{{ view.headline }}</span>
            @if (view.eyebrow) {
              <span class="retail-dept__count">{{ view.eyebrow }}</span>
            }
          </cx-generic-link>
        }
        @case ('deal') {
          <div class="retail-deal__inner">
            <span class="retail-deal__flag">{{ view.eyebrow || 'Today only' }}</span>
            <h2>{{ view.headline }}</h2>
            <div class="retail-rich" [innerHTML]="view.html"></div>
            <div class="retail-deal__clock" role="timer" aria-label="Time left">
              <span class="retail-deal__unit"><b>{{ left()[0] }}</b><small>hrs</small></span>
              <span class="retail-deal__unit"><b>{{ left()[1] }}</b><small>min</small></span>
              <span class="retail-deal__unit"><b>{{ left()[2] }}</b><small>sec</small></span>
            </div>
            @if (view.url) {
              <cx-generic-link [url]="view.url" class="retail-btn">{{ view.cta || 'See all deals' }}</cx-generic-link>
            }
          </div>
        }
        @case ('campaign') {
          <cx-generic-link [url]="view.url || '/'" class="retail-campaign__link">
            <span class="retail-campaign__copy">
              @if (view.eyebrow) {
                <small class="retail-eyebrow">{{ view.eyebrow }}</small>
              }
              <span class="retail-campaign__title">{{ view.headline }}</span>
              <span class="retail-rich" [innerHTML]="view.html"></span>
              <span class="retail-campaign__cta">{{ view.cta || 'Shop now' }} <span aria-hidden="true">&#8250;</span></span>
            </span>
            @if (view.media) {
              <span class="retail-campaign__art"><cx-media [container]="view.media" [alt]="''"></cx-media></span>
            }
          </cx-generic-link>
        }
        @case ('brand') {
          <cx-generic-link [url]="view.url || '/'" class="retail-brand__link">
            @if (view.media) {
              <cx-media [container]="view.media" [alt]="view.headline"></cx-media>
            } @else {
              <span class="retail-brand__name">{{ view.headline }}</span>
            }
            <span class="retail-brand__cta">Shop the brand</span>
          </cx-generic-link>
        }
        @case ('logo') {
          <cx-generic-link [url]="view.url || '/'" class="retail-logo__link">
            <cx-media [container]="view.media" [alt]="view.headline || 'Home'"></cx-media>
          </cx-generic-link>
        }
        @default {
          <cx-generic-link [url]="view.url || '/'" class="retail-plain__link">
            @if (view.media) {
              <cx-media [container]="view.media"></cx-media>
            }
            @if (view.headline) {
              <span class="retail-plain__headline">{{ view.headline }}</span>
            }
            <span class="retail-rich" [innerHTML]="view.html"></span>
          </cx-generic-link>
        }
      }
    }
  `,
})
export class RetailBannerComponent {
  private readonly component = inject<CmsComponentData<CmsBannerComponent>>(CmsComponentData);
  private readonly sanitizer = inject(DomSanitizer);
  private readonly categoryProducts = inject(ProductSearchByCategoryService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly renderer = inject(Renderer2);
  private readonly theme = inject(RetailThemeService);
  private readonly zone = inject(NgZone);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));

  private carousel?: HeroCarousel;
  private clock?: ReturnType<typeof setInterval>;

  /** Deal countdown: hours, minutes, seconds (dashes until the browser has the time). */
  readonly left = signal<[string, string, string]>(['--', '--', '--']);

  readonly view$: Observable<View> = this.component.data$.pipe(
    filter((data) => Boolean(data)),
    tap((data) => styleClasses(data).forEach((c) => this.renderer.addClass(this.host.nativeElement, c))),
    map((data) => {
      const kind = retailVariant(data, KINDS, 'plain');
      const { html: rest, cta } = splitCallToAction(data.content);
      const { eyebrow, html } = splitEyebrow(rest);
      return {
        kind,
        headline: data.headline ?? '',
        eyebrow,
        html: this.sanitizer.bypassSecurityTrustHtml(html),
        cta,
        url: data.urlLink ?? '',
        media: data.media as MediaContainer | undefined,
        products: [],
      } as View;
    }),
    tap((view) => this.start(view.kind)),
    switchMap((view) => {
      const category = view.kind === 'department' && !view.media ? /\/c\/([^/?#]+)/.exec(view.url)?.[1] : null;
      if (!category) {
        return of(view);
      }
      return this.categoryProducts.get({ categoryCode: decodeURIComponent(category), scope: RETAIL_TILE_SCOPE }).pipe(
        map((products) => ({
          ...view,
          products: (products ?? []).filter((p) => p.images?.['PRIMARY']).slice(0, 1),
        })),
        catchError(() => of(view)),
        startWith(view),
      );
    }),
  );

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.carousel?.detach();
      clearInterval(this.clock);
    });
  }

  /** Browser only: join the slot's hero carousel, or start the deal countdown. */
  private start(kind: Kind): void {
    if (!this.browser) {
      return;
    }
    if (kind === 'hero' && !this.carousel) {
      // the host is in the slot once Angular attached it; wait a tick for that
      setTimeout(() => {
        const slot = this.host.nativeElement.parentElement;
        if (slot && !this.carousel) {
          this.carousel = HeroCarousel.attach(slot, this.zone);
        }
      });
    }
    if (kind === 'deal' && !this.clock) {
      const tick = () => this.left.set(countdown(this.theme.dealEnd(new Date()).getTime() - Date.now()));
      // outside the zone: a ticking clock must not keep the app from becoming stable (hydration)
      this.clock = this.zone.runOutsideAngular(() => {
        setTimeout(tick);
        return setInterval(tick, 1000);
      });
    }
  }
}

function countdown(ms: number): [string, string, string] {
  const s = Math.max(0, Math.floor(ms / 1000));
  const pad = (n: number) => String(n).padStart(2, '0');
  return [pad(Math.floor(s / 3600)), pad(Math.floor((s % 3600) / 60)), pad(s % 60)];
}
