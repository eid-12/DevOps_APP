import { inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { AppConfigService } from './app-config.service';
import { AuthService } from './auth.service';

/** Before the first page: reads the public configuration and checks the stored session with the API. */
export function initializeApp(): () => Promise<void> {
  const auth = inject(AuthService);
  const config = inject(AppConfigService);
  return async () => {
    await Promise.all([config.load(), auth.token() && firstValueFrom(auth.ensureSession({ fresh: true }))]);
  };
}
