import { HttpErrorResponse } from '@angular/common/http';

/** Same check as the server (CasiDirect.EMAIL), so the visitor hears about a typo at once. */
export const EMAIL = /^[A-Za-z0-9._%+\-]{1,64}@[A-Za-z0-9.\-]{1,180}\.[A-Za-z]{2,24}$/;

/** The message of an OCC error body {"errors":[{"message":...}]}, or a fallback. */
export function errorMessage(error: unknown, fallback: string): string {
  const message = error instanceof HttpErrorResponse ? error.error?.errors?.[0]?.message : undefined;
  return typeof message === 'string' && message ? message : fallback;
}
