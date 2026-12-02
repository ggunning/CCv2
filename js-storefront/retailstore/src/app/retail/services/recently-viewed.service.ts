import { Injectable, inject, signal } from '@angular/core';
import { WindowRef } from '@spartacus/core';

const KEY = 'retail-recently-viewed';
const MAX = 16;

/**
 * The products this browser looked at, newest first (local storage, no backend). Product pages
 * add to it (RetailProductTitleComponent); RetailRecentlyViewedComponent shows it. On the server
 * the list is empty: nothing is read or written there.
 */
@Injectable({ providedIn: 'root' })
export class RecentlyViewedService {
  private readonly winRef = inject(WindowRef);
  private loaded = false;

  /** Product codes, newest first. Empty until `load()` ran in the browser. */
  readonly codes = signal<string[]>([]);

  /** Reads the list from local storage (browser only; call after the first render). */
  load(): void {
    if (this.loaded || !this.winRef.isBrowser()) {
      return;
    }
    this.loaded = true;
    try {
      const stored = JSON.parse(this.winRef.localStorage?.getItem(KEY) ?? '[]');
      this.codes.set(Array.isArray(stored) ? stored.filter((c) => typeof c === 'string').slice(0, MAX) : []);
    } catch {
      this.codes.set([]);
    }
  }

  remember(code: string | undefined): void {
    if (!code || !this.winRef.isBrowser()) {
      return;
    }
    this.load();
    const next = [code, ...this.codes().filter((c) => c !== code)].slice(0, MAX);
    this.codes.set(next);
    try {
      this.winRef.localStorage?.setItem(KEY, JSON.stringify(next));
    } catch {
      // private mode or full storage: the list lives on for this visit only
    }
  }
}
