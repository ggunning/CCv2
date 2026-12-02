import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, afterNextRender, inject } from '@angular/core';
import { ProductSearchPage } from '@spartacus/core';
import { PaginationComponent, ProductListComponentService } from '@spartacus/storefront';
import { Observable } from 'rxjs';
import { map } from 'rxjs/operators';
import { ListingViewService } from '../services/listing-view.service';
import { RetailProductCardComponent } from './retail-product-card.component';

interface HeaderView {
  eyebrow: string;
  title: string;
  count: number;
  sorts: { code: string; name: string }[];
  sort: string;
}

/**
 * CMSFlexComponent `RetailListingHeaderComponent`: the category name or the search term, the
 * number of results, the sort order and the grid/list switch. It reads the same search result
 * as the product list below it, so it costs no extra request.
 */
@Component({
  selector: 'retail-listing-header',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AsyncPipe],
  template: `
    @if (view$ | async; as view) {
      <div class="retail-listing__title">
        <small>{{ view.eyebrow }}</small>
        <h1>{{ view.title }}</h1>
        <span class="retail-listing__count"
          ><b>{{ view.count }}</b> {{ view.count === 1 ? 'result' : 'results' }}</span
        >
      </div>
      <div class="retail-listing__tools">
        @if (view.sorts.length) {
          <label class="retail-listing__sort">
            <span>Sort by</span>
            <select (change)="sort($any($event.target).value)" aria-label="Sort by">
              @for (option of view.sorts; track option.code) {
                <option [value]="option.code" [selected]="option.code === view.sort">{{ option.name }}</option>
              }
            </select>
          </label>
        }
        <div class="retail-listing__modes" role="group" aria-label="Show as">
          <button
            type="button"
            [class.is-active]="mode() === 'grid'"
            [attr.aria-pressed]="mode() === 'grid'"
            (click)="views.set('grid')"
            title="Grid"
          >
            <span class="retail-icon-grid" aria-hidden="true"></span><span class="retail-sr">Grid</span>
          </button>
          <button
            type="button"
            [class.is-active]="mode() === 'list'"
            [attr.aria-pressed]="mode() === 'list'"
            (click)="views.set('list')"
            title="List"
          >
            <span class="retail-icon-list" aria-hidden="true"></span><span class="retail-sr">List</span>
          </button>
        </div>
      </div>
    }
  `,
})
export class RetailListingHeaderComponent {
  private readonly listing = inject(ProductListComponentService);
  readonly views = inject(ListingViewService);
  readonly mode = this.views.mode;

  readonly view$: Observable<HeaderView> = this.listing.model$.pipe(
    map((page: ProductSearchPage) => {
      const search = page.freeTextSearch?.trim();
      const category = page.breadcrumbs?.find((b) => b.facetCode === 'allCategories' || b.facetCode === 'category');
      const sorts = (page.sorts ?? [])
        .filter((s) => s.code)
        .map((s) => ({ code: s.code!, name: s.name || s.code! }));
      return {
        eyebrow: search ? 'Search results for' : 'Shop',
        title: search ? `“${search}”` : (category?.facetValueName ?? page.breadcrumbs?.[0]?.facetValueName ?? 'All products'),
        count: page.pagination?.totalResults ?? 0,
        sorts,
        sort: page.pagination?.sort ?? page.sorts?.find((s) => s.selected)?.code ?? '',
      };
    }),
  );

  constructor() {
    afterNextRender(() => this.views.restore());
  }

  sort(code: string): void {
    this.listing.sort(code);
  }
}

/**
 * The results of a category or search page (CMSProductListComponent, ProductGridComponent,
 * SearchResultsListComponent): Retail product cards as a grid (4 to 6 columns on a wide screen,
 * 2 on a phone) or a list, and the pages. Facets are Spartacus' own component next to it.
 */
@Component({
  selector: 'retail-product-list',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AsyncPipe, PaginationComponent, RetailProductCardComponent],
  template: `
    @if (model$ | async; as model) {
      @if (model.products?.length) {
        <div class="retail-results" [class.is-list]="mode() === 'list'">
          @for (product of model.products; track product.code) {
            <retail-product-card [product]="product" [layout]="mode()"></retail-product-card>
          }
        </div>
        @if ((model.pagination?.totalPages ?? 0) > 1) {
          <div class="retail-results__pages">
            <cx-pagination [pagination]="model.pagination" queryParam="currentPage" [defaultPage]="0"></cx-pagination>
          </div>
        }
      } @else {
        <div class="retail-results__none">
          <h2>No products found</h2>
          <p>Try another search term, fewer filters or one of the departments in the menu.</p>
        </div>
      }
    }
  `,
})
export class RetailProductListComponent {
  readonly model$: Observable<ProductSearchPage> = inject(ProductListComponentService).model$;
  readonly mode = inject(ListingViewService).mode;
}
