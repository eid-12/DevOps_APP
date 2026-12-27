import { isPlatformServer } from '@angular/common';
import { PLATFORM_ID, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { AppConfigService } from './app-config.service';
import { AuthService } from './auth.service';

/** Before the first page: reads the public configuration and checks the stored session with the API. */
export function initializeApp(): () => Promise<void> {
  const auth = inject(AuthService);
  const config = inject(AppConfigService);
  const building = isPlatformServer(inject(PLATFORM_ID)); // there is no API while the home page is prerendered
  return async () => {
    if (building) return;
    await Promise.all([config.load(), auth.token() && firstValueFrom(auth.ensureSession({ fresh: true }))]);
  };
}
