import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, ElementRef, Renderer2, inject } from '@angular/core';
import {
  CmsProductCarouselComponent,
  CmsProductReferencesComponent,
  Product,
  ProductReferenceService,
  ProductSearchByCodeService,
} from '@spartacus/core';
import { CmsComponentData, CurrentProductService } from '@spartacus/storefront';
import { Observable, combineLatest, of } from 'rxjs';
import { distinctUntilChanged, filter, map, switchMap, tap } from 'rxjs/operators';
import { styleClasses } from '../retail-variant';
import { RetailShelfViewComponent } from './retail-shelf-view.component';

/** Products by code through the search API, with the fields a card needs (RetailModule adds it). */
export const RETAIL_CARD_SCOPE = 'retailCard';
export const RETAIL_CARD_ENDPOINT =
  'products/search?fields=products(code,purchasable,name,summary,manufacturer,price(FULL),stock(DEFAULT),images(DEFAULT,galleryIndex),baseProduct,averageRating,variantOptions,multidimensional,configurable)';

interface View {
  title: string;
  products: Product[];
  deal: boolean;
}

/** Products by code, in the given order, the ones the search does not know left out. */
export function productsByCode(search: ProductSearchByCodeService, codes: string[]): Observable<Product[]> {
  return codes.length
    ? combineLatest(codes.map((code) => search.get({ code, scope: RETAIL_CARD_SCOPE }))).pipe(
        map((products) => products.filter((p): p is Product => Boolean(p?.code))),
      )
    : of([]);
}

/**
 * ProductCarouselComponent as a Retail shelf (style class `retail-shelf`; `retail-shelf-deals`
 * adds a sale sticker to each card).
 */
@Component({
  selector: 'retail-shelf',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AsyncPipe, RetailShelfViewComponent],
  template: `
    @if (view$ | async; as view) {
      <retail-shelf-view [title]="view.title" [products]="view.products" [deal]="view.deal"></retail-shelf-view>
    }
  `,
})
export class RetailShelfComponent {
  private readonly component = inject<CmsComponentData<CmsProductCarouselComponent>>(CmsComponentData);
  private readonly search = inject(ProductSearchByCodeService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly renderer = inject(Renderer2);

  readonly view$: Observable<View> = this.component.data$.pipe(
    filter((data) => Boolean(data)),
    tap((data) => styleClasses(data).forEach((c) => this.renderer.addClass(this.host.nativeElement, c))),
    switchMap((data) => {
      const codes = (data.productCodes ?? '').trim().split(/\s+/).filter(Boolean);
      const deal = styleClasses(data).includes('retail-shelf-deals');
      return productsByCode(this.search, codes).pipe(
        map((products) => ({ title: data.title ?? '', products, deal })),
      );
    }),
  );
}

/**
 * ProductReferencesComponent (accessories, similar products...) as a Retail shelf of the
 * current product's references.
 */
@Component({
  selector: 'retail-references',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AsyncPipe, RetailShelfViewComponent],
  template: `
    @if (view$ | async; as view) {
      <retail-shelf-view [title]="view.title" [products]="view.products" [deal]="view.deal"></retail-shelf-view>
    }
  `,
})
export class RetailReferencesComponent {
  private readonly component = inject<CmsComponentData<CmsProductReferencesComponent>>(CmsComponentData);
  private readonly currentProduct = inject(CurrentProductService);
  private readonly references = inject(ProductReferenceService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly renderer = inject(Renderer2);

  readonly view$: Observable<View> = combineLatest([
    this.component.data$.pipe(
      filter((data) => Boolean(data)),
      tap((data) => styleClasses(data).forEach((c) => this.renderer.addClass(this.host.nativeElement, c))),
    ),
    this.currentProduct.getProduct().pipe(
      map((product) => product?.code ?? ''),
      filter(Boolean),
      distinctUntilChanged(),
    ),
  ]).pipe(
    switchMap(([data, code]) => {
      // the CMS may list several types ('SIMILAR,CROSSELLING'); OCC takes one per request, so load
      // all references of the product once and keep the wanted types here
      const types = (data.productReferenceTypes ?? '').split(/[\s,]+/).filter(Boolean);
      this.references.loadProductReferences(code);
      const max = Number(data.maximumNumberProducts) || 12;
      return this.references.getProductReferences(code, '').pipe(
        filter((refs) => Boolean(refs)),
        map((refs) => {
          const seen = new Set<string>();
          const products = refs
            .filter((ref) => !types.length || types.includes(ref.referenceType ?? ''))
            .map((ref) => ref.target)
            .filter((p): p is Product => Boolean(p?.code) && !seen.has(p!.code!) && Boolean(seen.add(p!.code!)))
            .slice(0, max);
          return { title: data.title ?? '', products, deal: styleClasses(data).includes('retail-shelf-deals') };
        }),
      );
    }),
  );
}
