import { Injectable, inject, signal } from '@angular/core';
import { WindowRef } from '@spartacus/core';

export type ListingMode = 'grid' | 'list';
const KEY = 'retail-listing-mode';

/**
 * Grid or list on category and search pages: the listing header switches it, the product list
 * follows. Remembered in the browser; the server always renders the grid.
 */
@Injectable({ providedIn: 'root' })
export class ListingViewService {
  private readonly winRef = inject(WindowRef);
  private restored = false;

  readonly mode = signal<ListingMode>('grid');

  /** Picks up the shopper's last choice (browser only, after the first render). */
  restore(): void {
    if (this.restored || !this.winRef.isBrowser()) {
      return;
    }
    this.restored = true;
    try {
      if (this.winRef.localStorage?.getItem(KEY) === 'list') {
        this.mode.set('list');
      }
    } catch {
      // no storage: stay on the grid
    }
  }

  set(mode: ListingMode): void {
    this.mode.set(mode);
    try {
      this.winRef.localStorage?.setItem(KEY, mode);
    } catch {
      // ignore
    }
  }
}
