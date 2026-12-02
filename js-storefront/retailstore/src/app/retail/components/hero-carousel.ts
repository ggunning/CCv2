import { NgZone } from '@angular/core';

const SLIDE = 'retail-hero';
const AUTOPLAY_MS = 6000;

/**
 * Turns the `retail-hero` banners of one slot into a single carousel: the slides sit on top of
 * each other (CSS grid), one is `is-active`; arrows, dots, swipe and autoplay (paused while the
 * pointer or the focus is on it, and for reduced motion). Browser only: every hero banner
 * attaches to its slot element, the first one creates the controller, the last one to leave
 * removes it. Without it (server-side rendering) the stylesheet shows the first slide.
 */
export class HeroCarousel {
  private static readonly bySlot = new WeakMap<HTMLElement, HeroCarousel>();

  static attach(slot: HTMLElement, zone: NgZone): HeroCarousel {
    let carousel = HeroCarousel.bySlot.get(slot);
    if (!carousel) {
      carousel = new HeroCarousel(slot, zone);
      HeroCarousel.bySlot.set(slot, carousel);
    }
    carousel.users++;
    carousel.refresh();
    return carousel;
  }

  private users = 0;
  private index = 0;
  private count = 0;
  private paused = false;
  private timer?: ReturnType<typeof setInterval>;
  private readonly controls: HTMLElement;
  private readonly dots: HTMLElement;
  private readonly observer: MutationObserver;
  private touchX: number | null = null;
  private readonly listeners: [string, EventListener][] = [];

  private constructor(
    private readonly slot: HTMLElement,
    private readonly zone: NgZone,
  ) {
    const doc = slot.ownerDocument;
    slot.classList.add('retail-hero-carousel');

    this.controls = doc.createElement('div');
    this.controls.className = 'retail-hero__controls';
    const prev = this.button('retail-hero__arrow retail-hero__arrow--prev', 'Previous slide', '‹', () => this.go(this.index - 1));
    this.dots = doc.createElement('div');
    this.dots.className = 'retail-hero__dots';
    const next = this.button('retail-hero__arrow retail-hero__arrow--next', 'Next slide', '›', () => this.go(this.index + 1));
    this.controls.append(prev, this.dots, next);
    slot.appendChild(this.controls);

    this.zone.runOutsideAngular(() => {
      this.on('mouseenter', () => (this.paused = true));
      this.on('mouseleave', () => (this.paused = false));
      this.on('focusin', () => (this.paused = true));
      this.on('focusout', () => (this.paused = false));
      this.on('touchstart', (e) => (this.touchX = (e as TouchEvent).touches[0]?.clientX ?? null));
      this.on('touchend', (e) => {
        const x = (e as TouchEvent).changedTouches[0]?.clientX;
        if (this.touchX !== null && x !== undefined && Math.abs(x - this.touchX) > 40) {
          this.go(this.index + (x < this.touchX ? 1 : -1));
        }
        this.touchX = null;
      });
      const still = doc.defaultView?.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
      if (!still) {
        this.timer = setInterval(() => !this.paused && this.count > 1 && this.go(this.index + 1), AUTOPLAY_MS);
      }
    });

    // the banners arrive one by one (and get their classes when their data is there)
    this.observer = new MutationObserver(() => this.refresh());
    this.observer.observe(slot, { childList: true, subtree: true, attributes: true, attributeFilter: ['class'] });
  }

  detach(): void {
    if (--this.users > 0) {
      this.refresh();
      return;
    }
    clearInterval(this.timer);
    this.observer.disconnect();
    this.listeners.forEach(([type, fn]) => this.slot.removeEventListener(type, fn));
    this.controls.remove();
    this.slot.classList.remove('retail-hero-carousel');
    this.slides().forEach((s) => s.classList.remove('is-active'));
    HeroCarousel.bySlot.delete(this.slot);
  }

  private slides(): HTMLElement[] {
    return Array.from(this.slot.children).filter((el): el is HTMLElement => el.classList.contains(SLIDE));
  }

  private refresh(): void {
    const slides = this.slides();
    if (slides.length !== this.count) {
      this.count = slides.length;
      this.dots.replaceChildren(
        ...slides.map((_, i) => this.button('retail-hero__dot', `Slide ${i + 1} of ${slides.length}`, '', () => this.go(i))),
      );
      this.controls.hidden = slides.length < 2;
    }
    this.show(slides);
  }

  private go(i: number): void {
    if (!this.count) {
      return;
    }
    this.index = (i + this.count) % this.count;
    this.show(this.slides());
  }

  private show(slides: HTMLElement[]): void {
    this.index = this.count ? this.index % this.count : 0;
    slides.forEach((slide, i) => {
      const active = i === this.index;
      if (slide.classList.contains('is-active') !== active) {
        slide.classList.toggle('is-active', active);
        slide.setAttribute('aria-hidden', String(!active));
      }
    });
    Array.from(this.dots.children).forEach((dot, i) => {
      const current = i === this.index;
      if (dot.classList.contains('is-active') !== current) {
        dot.classList.toggle('is-active', current);
        dot.setAttribute('aria-current', String(current));
      }
    });
  }

  private button(className: string, label: string, text: string, click: () => void): HTMLButtonElement {
    const button = this.slot.ownerDocument.createElement('button');
    button.type = 'button';
    button.className = className;
    button.setAttribute('aria-label', label);
    button.textContent = text;
    button.addEventListener('click', click);
    return button;
  }

  private on(type: string, fn: EventListener): void {
    this.slot.addEventListener(type, fn, { passive: true });
    this.listeners.push([type, fn]);
  }
}
