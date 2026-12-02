import { DatePipe, formatDate } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { GlobalMessageService, GlobalMessageType, OccEndpointsService, UserIdService } from '@spartacus/core';
import { Observable } from 'rxjs';
import { map, switchMap, take } from 'rxjs/operators';
import { errorMessage } from './newsletter';
import { normalizeSerial, ProductOverview, PURCHASED_AT, RegisteredProduct, serialLooksRight } from './products';

/**
 * My Account > My products (CMS flex component "CasiMyProductsComponent" on /my-account/products): the consumer's
 * registered kits in Sales and Service Cloud with serial, warranty and Update Plan, a form to register a kit bought
 * elsewhere (the serial can come in as ?serial=, from /register and the QR code in the box), Update Plans that are not
 * linked to a kit yet, and "Report a problem", which opens a ticket about that kit.
 */
@Component({
  selector: 'casi-my-products',
  imports: [DatePipe, FormsModule, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="casi-products" aria-labelledby="casi-products-title">
      <h2 id="casi-products-title">My products</h2>
      <p class="casi-products-intro">
        Registered kits get a {{ overview()?.warrantyYears ?? 2 }}-year warranty, and our team sees which kit you mean
        when you ask for help. Kits you buy here while signed in are registered for you.
      </p>

      @if (failure()) {
        <p class="casi-products-error" role="alert">{{ failure() }}</p>
      }
      @if (loading()) {
        <p>Loading your products...</p>
      }

      @for (plan of overview()?.unlinkedPlans ?? []; track plan.order) {
        <div class="casi-products-plan" role="region" [attr.aria-label]="'Update Plan from order ' + plan.order">
          <p>
            <strong>{{ plan.count === 1 ? 'An Update Plan' : plan.count + ' Update Plans' }}</strong>
            from order {{ plan.order }} {{ plan.count === 1 ? 'is' : 'are' }} not linked to a kit yet.
          </p>
          @if (products().length) {
            <label>
              Kit
              <select [(ngModel)]="planTarget[plan.order]" [name]="'plan-' + plan.order">
                @for (p of products(); track p.serial) {
                  <option [value]="p.serial">{{ p.name }} ({{ p.serial }})</option>
                }
              </select>
            </label>
            <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="linkPlan(plan.order)">
              Link the plan
            </button>
          } @else {
            <p>Register your kit below, then link the plan to it.</p>
          }
        </div>
      }

      @if (overview() && !products().length) {
        <p>You have no registered products yet.</p>
      }
      <ul class="casi-products-list">
        @for (p of products(); track p.serial) {
          <li class="casi-product-card" [class.casi-product-card--new]="p.serial === justAdded()">
            <h3>{{ p.name }}</h3>
            <dl>
              <dt>Serial number</dt>
              <dd><code>{{ p.serial }}</code></dd>
              @if (p.purchaseDate) {
                <dt>Bought</dt>
                <dd>{{ p.purchaseDate | date: 'longDate' }}</dd>
              }
              <dt>Warranty</dt>
              <dd>{{ p.warrantyUntil ? 'until ' + (p.warrantyUntil | date: 'longDate') : 'none' }}</dd>
              <dt>Update Plan</dt>
              <dd>
                @if (p.planUntil) {
                  {{ p.planActive ? 'active until' : 'ended' }} {{ p.planUntil | date: 'longDate' }}
                } @else {
                  none - <a [routerLink]="['/c/cd-plans']">add an Update Plan</a>
                }
              </dd>
              @if (p.order) {
                <dt>Order</dt>
                <dd>{{ p.order }}</dd>
              }
            </dl>
            <a class="btn btn-secondary btn-sm" [routerLink]="['/my-account/support-tickets']"
               [queryParams]="{ ticket: 'new', about: 'product:' + p.serial }">Report a problem</a>
          </li>
        }
      </ul>

      <form class="casi-products-register" (ngSubmit)="register()" aria-labelledby="casi-register-title">
        <h3 id="casi-register-title">Register a product</h3>
        <p>For a kit you bought in a store or got as a present. The serial number is printed inside the box lid.</p>
        <label>
          Serial number
          <input class="form-control" name="serial" [(ngModel)]="serial" autocomplete="off" spellcheck="false"
                 placeholder="CASI-SK-7K4Q-92XD" (blur)="serial = normalize(serial) || serial" required />
        </label>
        @if (serial && !serialOk()) {
          <p class="casi-products-hint">That does not look like a CASI serial number yet: check the letters and digits.</p>
        }
        <label>
          Bought on
          <input class="form-control" type="date" name="purchaseDate" [(ngModel)]="purchaseDate" [max]="today" required />
        </label>
        <label>
          Where
          <select class="form-control" name="purchasedAt" [(ngModel)]="purchasedAt">
            @for (w of where; track w.key) {
              <option [value]="w.key">{{ w.label }}</option>
            }
          </select>
        </label>
        <button class="btn btn-primary" type="submit" [disabled]="busy() || !serialOk()">Register</button>
      </form>
    </section>
  `,
})
export class CasiMyProductsComponent implements OnInit {
  private readonly http = inject(HttpClient);
  private readonly occ = inject(OccEndpointsService);
  private readonly userIdService = inject(UserIdService);
  private readonly messages = inject(GlobalMessageService);
  private readonly route = inject(ActivatedRoute);

  readonly where = PURCHASED_AT;
  // The shopper's own calendar day (toISOString would give the UTC day: yesterday just after midnight in Germany)
  readonly today = formatDate(new Date(), 'yyyy-MM-dd', 'en-US');
  readonly normalize = normalizeSerial;

  readonly overview = signal<ProductOverview | null>(null);
  readonly products = computed<RegisteredProduct[]>(() => this.overview()?.products ?? []);
  readonly loading = signal(false);
  readonly busy = signal(false);
  readonly failure = signal<string | null>(null);
  readonly justAdded = signal<string | null>(null);

  serial = '';
  purchaseDate = this.today;
  purchasedAt = 'store';
  /** Order code -> the serial of the kit its plan goes to. */
  planTarget: Record<string, string> = {};

  ngOnInit(): void {
    this.serial = normalizeSerial(this.route.snapshot.queryParamMap.get('serial') ?? '') || '';
    this.load();
  }

  serialOk(): boolean {
    return serialLooksRight(this.serial);
  }

  load(): void {
    this.loading.set(true);
    this.url('casiProducts')
      .pipe(switchMap((url) => this.http.get<ProductOverview>(url)))
      .subscribe({
        next: (overview) => {
          this.loading.set(false);
          this.failure.set(null);
          this.overview.set(overview);
          for (const plan of overview.unlinkedPlans) {
            this.planTarget[plan.order] ??= overview.products.find((p) => !p.planActive)?.serial ?? overview.products[0]?.serial ?? '';
          }
        },
        error: (e) => {
          this.loading.set(false);
          this.failure.set(errorMessage(e, 'Your products could not be loaded. Please try again later.'));
        },
      });
  }

  register(): void {
    if (!this.serialOk()) {
      return;
    }
    this.busy.set(true);
    const body = { serial: normalizeSerial(this.serial), purchaseDate: this.purchaseDate, purchasedAt: this.purchasedAt };
    this.url('casiProducts')
      .pipe(switchMap((url) => this.http.post<RegisteredProduct>(url, body)))
      .subscribe({
        next: (product) => {
          this.busy.set(false);
          this.serial = '';
          this.justAdded.set(product.serial);
          this.messages.add(`${product.name} ${product.serial} is registered.`, GlobalMessageType.MSG_TYPE_CONFIRMATION);
          this.load();
        },
        error: (e) => {
          this.busy.set(false);
          this.messages.add(errorMessage(e, 'The product could not be registered.'), GlobalMessageType.MSG_TYPE_ERROR);
        },
      });
  }

  linkPlan(order: string): void {
    const serial = this.planTarget[order];
    if (!serial) {
      return;
    }
    this.busy.set(true);
    this.url('casiProductPlan', serial)
      .pipe(switchMap((url) => this.http.post<RegisteredProduct>(url, { order })))
      .subscribe({
        next: (product) => {
          this.busy.set(false);
          this.messages.add(`The Update Plan now runs until ${product.planUntil} for ${product.serial}.`,
            GlobalMessageType.MSG_TYPE_CONFIRMATION);
          this.load();
        },
        error: (e) => {
          this.busy.set(false);
          this.messages.add(errorMessage(e, 'The plan could not be linked.'), GlobalMessageType.MSG_TYPE_ERROR);
        },
      });
  }

  private url(endpoint: string, serial?: string): Observable<string> {
    return this.userIdService.takeUserId(true).pipe(
      take(1),
      map((userId) => this.occ.buildUrl(endpoint, { urlParams: { userId, serial } })),
    );
  }
}
