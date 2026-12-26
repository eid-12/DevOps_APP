import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { NgxSpinnerService } from 'ngx-spinner';
import { finalize } from 'rxjs';

/** Quicker answers come without a flash of the overlay. */
const SHOW_AFTER_MS = 250;
/** Changes that show their own progress, or none. */
const QUIET = /\/(notifications|exec|auth)(\/|$)/;

let pending = 0;
let showing: ReturnType<typeof setTimeout> | undefined;

/** Covers the page while a slow change is on its way. Reading never does: pages show what they are waiting for. */
export const loadingInterceptor: HttpInterceptorFn = (request, next) => {
  if (request.method === 'GET' || QUIET.test(request.url)) return next(request);

  const spinner = inject(NgxSpinnerService);
  if (pending++ === 0) showing = setTimeout(() => void spinner.show('api'), SHOW_AFTER_MS);
  return next(request).pipe(finalize(() => {
    if (--pending > 0) return;
    clearTimeout(showing);
    void spinner.hide('api');
  }));
};
