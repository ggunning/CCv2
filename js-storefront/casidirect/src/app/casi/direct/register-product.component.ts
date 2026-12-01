import { AsyncPipe, isPlatformBrowser } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, PLATFORM_ID } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { AuthService } from '@spartacus/core';
import { filter, take } from 'rxjs/operators';
import { normalizeSerial } from './products';

/**
 * The page the QR code in the box points to (CMS flex component "CasiRegisterProductComponent" on /register,
 * e.g. /register?serial=CASI-SK-7K4Q-92XD). Signed in: straight on to My products with the serial filled in.
 * Not signed in: what registration gives you, and a button to My products, which asks for sign-in first and comes
 * back afterwards (Spartacus' AuthGuard keeps the address).
 */
@Component({
  selector: 'casi-register-product',
  imports: [AsyncPipe, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="casi-register-product" aria-labelledby="casi-register-product-title">
      <h1 id="casi-register-product-title">Register your CASI kit</h1>
      @if (serial) {
        <p>Serial number <code>{{ serial }}</code></p>
      }
      <ul>
        <li>A 2-year warranty on your kit</li>
        <li>Your Update Plan linked to the kit, with new templates every quarter</li>
        <li>Help from our team that knows which kit you have</li>
      </ul>
      @if ((loggedIn$ | async) === false) {
        <p>Sign in or create a free account to register it.</p>
        <a class="btn btn-primary" [routerLink]="['/my-account/products']" [queryParams]="serial ? { serial } : {}">
          Sign in and register
        </a>
        <p class="casi-register-product-alt">
          No account yet? <a [routerLink]="['/login/register']">Create one</a>, then come back to this page.
        </p>
      }
    </section>
  `,
})
export class CasiRegisterProductComponent {
  private readonly router = inject(Router);
  readonly serial = normalizeSerial(inject(ActivatedRoute).snapshot.queryParamMap.get('serial') ?? '');
  readonly loggedIn$ = inject(AuthService).isUserLoggedIn();

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) {
      return;
    }
    this.loggedIn$
      .pipe(
        filter((loggedIn) => loggedIn),
        take(1),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe(() =>
        this.router.navigate(['/my-account/products'], { queryParams: this.serial ? { serial: this.serial } : {} }),
      );
  }
}
