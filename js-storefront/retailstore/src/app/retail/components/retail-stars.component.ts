import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

/** Five stars filled to the rating, with the number of reviews next to them. */
@Component({
  selector: 'retail-stars',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'retail-stars' },
  template: `
    <span
      class="retail-stars__bar"
      role="img"
      [attr.aria-label]="label()"
      [style.--retail-rating]="percent()"
    ></span>
    @if (count() !== undefined && count() !== null) {
      <span class="retail-stars__count">({{ count() }})</span>
    }
  `,
})
export class RetailStarsComponent {
  readonly rating = input<number | undefined>(undefined);
  readonly count = input<number | undefined>(undefined);

  readonly percent = computed(() => `${Math.max(0, Math.min(5, this.rating() ?? 0)) * 20}%`);
  readonly label = computed(() => `Rated ${(this.rating() ?? 0).toFixed(1)} out of 5`);
}
