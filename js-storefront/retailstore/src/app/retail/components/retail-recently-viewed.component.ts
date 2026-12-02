import {
  ChangeDetectionStrategy,
  Component,
  afterNextRender,
  computed,
  inject,
} from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { ProductSearchByCodeService } from '@spartacus/core';
import { CurrentProductService } from '@spartacus/storefront';
import { combineLatest } from 'rxjs';
import { map, startWith, switchMap } from 'rxjs/operators';
import { RecentlyViewedService } from '../services/recently-viewed.service';
import { RetailShelfViewComponent } from './retail-shelf-view.component';
import { productsByCode } from './retail-shelf.component';

const SHOWN = 12;

/**
 * CMSFlexComponent `RetailRecentlyViewedComponent`: a shelf of the products this browser looked
 * at (local storage, no backend), without the product on screen. Hidden while the list is
 * empty. The server renders nothing: the list is only read after the first render in the browser.
 */
@Component({
  selector: 'retail-recently-viewed',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RetailShelfViewComponent],
  host: { '[class.is-empty]': '!products().length' },
  template: `
    @if (products().length) {
      <retail-shelf-view title="Recently viewed" [products]="products()"></retail-shelf-view>
    }
  `,
})
export class RetailRecentlyViewedComponent {
  private readonly recent = inject(RecentlyViewedService);
  private readonly search = inject(ProductSearchByCodeService);

  private readonly current = toSignal(
    inject(CurrentProductService)
      .getProduct()
      .pipe(map((p) => p?.code ?? '')),
    { initialValue: '' },
  );

  private readonly codes = computed(() =>
    this.recent
      .codes()
      .filter((code) => code !== this.current())
      .slice(0, SHOWN),
  );

  readonly products = toSignal(
    combineLatest([toObservable(this.codes)]).pipe(
      switchMap(([codes]) => productsByCode(this.search, codes).pipe(startWith([]))),
    ),
    { initialValue: [] },
  );

  constructor() {
    afterNextRender(() => this.recent.load());
  }
}
