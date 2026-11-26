import { isPlatformBrowser } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, PLATFORM_ID } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AuthService, OccEndpointsService, UserIdService } from '@spartacus/core';
import { EMPTY, of } from 'rxjs';
import { catchError, distinctUntilChanged, filter, map, switchMap, take } from 'rxjs/operators';

const DONE = 'casiAccountLinked';

/**
 * No visible output. Once someone is signed in, asks casiserviceocc whether their customer account is linked to
 * S/4HANA (GET /users/{userId}/casiaccount) and, if not, sets it up (POST): S/4 business partner, Sales and
 * Service Cloud individual customer, newsletter consent. This catches a guest who kept their account on the order
 * confirmation page (Commerce's guest conversion has no event of its own) and a registration whose set-up failed.
 * Asked once per browser session; the server side is repeatable anyway.
 */
@Component({
  selector: 'casi-account-link',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: '',
})
export class CasiAccountLinkComponent {
  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) {
      return;
    }
    const http = inject(HttpClient);
    const occ = inject(OccEndpointsService);
    const userIdService = inject(UserIdService);
    inject(AuthService)
      .isUserLoggedIn()
      .pipe(
        distinctUntilChanged(),
        filter((loggedIn) => loggedIn && !sessionFlag()),
        switchMap(() => userIdService.takeUserId(true).pipe(take(1))),
        map((userId) => occ.buildUrl('casiAccount', { urlParams: { userId } })),
        switchMap((url) =>
          http.get<{ linked: boolean }>(url).pipe(
            switchMap((state) => (state.linked ? of(state) : http.post(url, {}))),
            catchError(() => EMPTY),
          ),
        ),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe(() => setSessionFlag());
  }
}

function sessionFlag(): boolean {
  try {
    return sessionStorage.getItem(DONE) === '1';
  } catch {
    return false;
  }
}

function setSessionFlag(): void {
  try {
    sessionStorage.setItem(DONE, '1');
  } catch {
    // private mode: ask again next time; the server side is repeatable
  }
}
