import { APP_INITIALIZER, ErrorHandler, importProvidersFrom, provideZoneChangeDetection } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';
import { provideAnimations } from '@angular/platform-browser/animations';
import {
  RouteReuseStrategy,
  TitleStrategy,
  provideRouter,
  withComponentInputBinding,
  withInMemoryScrolling,
  withPreloading,
  withRouterConfig
} from '@angular/router';
import { provideHttpClient, withFetch, withInterceptors } from '@angular/common/http';
import { NgxSpinnerModule } from 'ngx-spinner';
import { MessageService } from 'primeng/api';
import { providePrimeNG } from 'primeng/config';
import { definePreset } from '@primeuix/themes';
import Lara from '@primeuix/themes/lara';
import { AppComponent } from './app/app.component';
import { routes } from './app/app.routes';
import { authInterceptor } from './app/core/auth.interceptor';
import { apiErrorInterceptor } from './app/core/api-error.interceptor';
import { loadingInterceptor } from './app/core/loading.interceptor';
import { SelectivePreloadStrategy } from './app/core/selective-preload.strategy';
import { CloudBaseTitleStrategy } from './app/core/title.strategy';
import { FreshPageReuseStrategy } from './app/core/fresh-page-reuse.strategy';
import { AppErrorHandler } from './app/core/app-error.handler';
import { initializeApp } from './app/core/app-init';

// PrimeNG drawn with CloudBase's own ink, greys and square corners (see styles/_tokens.scss), so its controls and
// ours are one set. The site has a single light look; '.cb-dark' is never set and only keeps Lara's dark one off.
const CloudBasePreset = definePreset(Lara, {
  primitive: {
    borderRadius: { none: '0', xs: '3px', sm: '3px', md: '3px', lg: '3px', xl: '3px' }
  },
  semantic: {
    primary: {
      50: '#f8f5f0', 100: '#f2efea', 200: '#dad3c8', 300: '#aba294', 400: '#978e80',
      500: '#69635a', 600: '#4d4841', 700: '#3a3631', 800: '#2f2b27', 900: '#26231f', 950: '#171513'
    },
    colorScheme: {
      light: {
        primary: {
          color: '{primary.900}',
          contrastColor: '#ffffff',
          hoverColor: '{primary.700}',
          activeColor: '{primary.600}'
        }
      }
    }
  }
});

bootstrapApplication(AppComponent, {
  providers: [
    provideZoneChangeDetection({ eventCoalescing: true }),
    provideAnimations(),
    providePrimeNG({ theme: { preset: CloudBasePreset, options: { darkModeSelector: '.cb-dark' } } }),
    provideRouter(
      routes,
      withComponentInputBinding(),
      withInMemoryScrolling({
        scrollPositionRestoration: 'enabled',
        anchorScrolling: 'enabled'
      }),
      withPreloading(SelectivePreloadStrategy),
      withRouterConfig({
        paramsInheritanceStrategy: 'always',
        onSameUrlNavigation: 'reload'
      })
    ),
    provideHttpClient(
      withFetch(),
      withInterceptors([authInterceptor, loadingInterceptor, apiErrorInterceptor])
    ),
    importProvidersFrom(
      NgxSpinnerModule.forRoot({
        type: 'ball-scale-multiple'
      })
    ),
    MessageService,
    { provide: TitleStrategy, useClass: CloudBaseTitleStrategy },
    { provide: RouteReuseStrategy, useClass: FreshPageReuseStrategy },
    { provide: ErrorHandler, useClass: AppErrorHandler },
    {
      provide: APP_INITIALIZER,
      useFactory: initializeApp,
      multi: true
    }
  ]
}).catch((err) => console.error(err));
