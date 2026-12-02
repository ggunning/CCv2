import { AsyncPipe, isPlatformBrowser } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  HostListener,
  NgZone,
  PLATFORM_ID,
  Renderer2,
  inject,
  signal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DomSanitizer, SafeHtml } from '@angular/platform-browser';
import { Router } from '@angular/router';
import { CmsParagraphComponent } from '@spartacus/core';
import { CmsComponentData } from '@spartacus/storefront';
import { Observable } from 'rxjs';
import { filter, map, tap } from 'rxjs/operators';
import { retailVariant, splitCallToAction, styleClasses } from '../retail-variant';
import { RetailThemeService } from '../services/retail-theme.service';

type Kind = 'theme' | 'promo-bar' | 'newsletter' | 'html';
interface View {
  kind: Kind;
  html: SafeHtml;
  /** promo bar: one entry per message (`span`) */
  messages: SafeHtml[];
  /** newsletter: the button label */
  cta: string;
}

const KINDS: readonly Kind[] = ['theme', 'promo-bar', 'newsletter'];

/**
 * CMSParagraphComponent in the Retail looks:
 *  - `retail-theme`: not shown; its tokens become the site's colours and settings (RetailThemeService);
 *  - `retail-promo-bar`: the strip above the header, one message per `span`; on small screens the
 *    messages take turns;
 *  - `retail-newsletter`: text with an e-mail field; `[[Label]]` is the button (demo: thanks, no backend);
 *  - anything else: the HTML as written. The other classes (`retail-services`, `retail-payments`,
 *    `retail-notice`, `retail-page-hero`, `retail-prose`, `retail-faq`, `retail-callout`,
 *    `retail-empty`, `retail-auth-why`) are looks of the stylesheet (src/styles/retail).
 */
@Component({
  selector: 'retail-paragraph',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AsyncPipe, FormsModule],
  template: `
    @if (view$ | async; as view) {
      @switch (view.kind) {
        @case ('promo-bar') {
          @if (view.messages.length) {
            <div class="retail-promo__track" aria-live="off">
              @for (message of view.messages; track $index) {
                <span class="retail-promo__item" [class.is-active]="$index === active() % view.messages.length" [innerHTML]="message"></span>
              }
            </div>
          } @else {
            <div class="retail-rich" [innerHTML]="view.html"></div>
          }
        }
        @case ('newsletter') {
          <div class="retail-newsletter__copy retail-rich" [innerHTML]="view.html"></div>
          @if (subscribed()) {
            <p class="retail-newsletter__thanks" role="status">
              <b>Thank you!</b> Look out for our next deals in your inbox.
            </p>
          } @else {
            <form class="retail-newsletter__form" (ngSubmit)="subscribe()">
              <label class="retail-sr" [for]="fieldId">E-mail address</label>
              <input
                [id]="fieldId"
                type="email"
                name="email"
                required
                autocomplete="email"
                placeholder="Your e-mail address"
                [(ngModel)]="email"
              />
              <button type="submit">{{ view.cta || 'Sign up' }}</button>
            </form>
          }
        }
        @case ('html') {
          <div class="retail-rich" [innerHTML]="view.html"></div>
        }
      }
    }
  `,
})
export class RetailParagraphComponent {
  private static count = 0;

  private readonly component = inject<CmsComponentData<CmsParagraphComponent>>(CmsComponentData);
  private readonly sanitizer = inject(DomSanitizer);
  private readonly router = inject(Router);
  private readonly theme = inject(RetailThemeService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly renderer = inject(Renderer2);

  readonly fieldId = `retail-newsletter-${++RetailParagraphComponent.count}`;
  /** Promo bar: the message shown on small screens. */
  readonly active = signal(0);
  readonly subscribed = signal(false);
  email = '';

  readonly view$: Observable<View> = this.component.data$.pipe(
    filter((data) => Boolean(data)),
    tap((data) => styleClasses(data).forEach((c) => this.renderer.addClass(this.host.nativeElement, c))),
    map((data) => {
      const kind = retailVariant(data, KINDS, 'html');
      const content = data.content ?? '';
      if (kind === 'theme') {
        this.theme.apply(content);
      } else if (kind === 'promo-bar') {
        this.rotate();
      }
      const { html, cta } = kind === 'newsletter' ? splitCallToAction(content) : { html: content, cta: '' };
      const messages =
        kind === 'promo-bar'
          ? Array.from(content.matchAll(/<span[^>]*>([\s\S]*?)<\/span>/gi), (m) =>
              this.sanitizer.bypassSecurityTrustHtml(m[1]),
            )
          : [];
      return { kind, html: this.sanitizer.bypassSecurityTrustHtml(html), messages, cta };
    }),
  );

  private readonly zone = inject(NgZone);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  private rotation?: ReturnType<typeof setInterval>;

  constructor() {
    inject(DestroyRef).onDestroy(() => clearInterval(this.rotation));
  }

  /** Promo bar, browser only: the next message every few seconds (outside Angular's zone). */
  private rotate(): void {
    if (this.browser && !this.rotation) {
      this.rotation = this.zone.runOutsideAngular(() => setInterval(() => this.active.update((i) => i + 1), 4500));
    }
  }

  subscribe(): void {
    if (/^\S+@\S+\.\S+$/.test(this.email.trim())) {
      this.subscribed.set(true);
    }
  }

  /** Links written in the CMS stay inside the app (and keep the site, language and currency). */
  @HostListener('click', ['$event'])
  handleClick(event: Event): void {
    const anchor = (event.target as HTMLElement | null)?.closest?.('a');
    const href = anchor?.getAttribute('href');
    if (!anchor || !href || anchor.target === '_blank' || href.startsWith('#')) {
      return;
    }
    const page = new URL(anchor.ownerDocument.URL);
    if (anchor.host === page.host) {
      event.preventDefault();
      this.router.navigateByUrl(href.replace(page.origin, ''));
    }
  }
}
