import { mergeApplicationConfig } from '@angular/core';
import { BootstrapContext, bootstrapApplication } from '@angular/platform-browser';
import { RenderMode, ServerRoute, provideServerRendering, withRoutes } from '@angular/ssr';
import { AppComponent } from './app/app.component';
import { appConfig } from './app/app.config';

/**
 * Used only while building: the home page is written out as finished HTML in both languages, so visitors and search
 * engines get its text at once. Every other page is drawn in the browser. No server runs this in production.
 */
const pages: ServerRoute[] = [
  { path: '', renderMode: RenderMode.Prerender },
  { path: 'ar', renderMode: RenderMode.Prerender },
  { path: '**', renderMode: RenderMode.Client }
];

const buildConfig = mergeApplicationConfig(appConfig, { providers: [provideServerRendering(withRoutes(pages))] });

export default (context: BootstrapContext) => bootstrapApplication(AppComponent, buildConfig, context);
