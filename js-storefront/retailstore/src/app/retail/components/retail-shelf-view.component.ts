import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  input,
  viewChild,
} from '@angular/core';
import { Product } from '@spartacus/core';
import { RetailProductCardComponent } from './retail-product-card.component';

/**
 * A shelf: heading with arrows and a row of product cards that scrolls sideways with the finger,
 * the wheel or the arrows (scroll-snap). Shared by the product carousel, the product references
 * and the recently viewed products.
 */
@Component({
  selector: 'retail-shelf-view',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RetailProductCardComponent],
  host: { class: 'retail-shelf' },
  template: `
    @if (products().length) {
      <div class="retail-shelf__head">
        <h2>{{ title() }}</h2>
        <div class="retail-shelf__arrows">
          <button type="button" (click)="scroll(-1)" aria-label="Scroll back">&#8249;</button>
          <button type="button" (click)="scroll(1)" aria-label="Scroll forward">&#8250;</button>
        </div>
      </div>
      <div class="retail-shelf__track" #track>
        @for (product of products(); track product.code) {
          <retail-product-card [product]="product" [deal]="deal()"></retail-product-card>
        }
      </div>
    }
  `,
})
export class RetailShelfViewComponent {
  readonly title = input('');
  readonly products = input<Product[]>([]);
  readonly deal = input(false);

  private readonly track = viewChild<ElementRef<HTMLElement>>('track');

  scroll(direction: 1 | -1): void {
    const el = this.track()?.nativeElement;
    el?.scrollBy({ left: direction * el.clientWidth * 0.85, behavior: 'smooth' });
  }
}
