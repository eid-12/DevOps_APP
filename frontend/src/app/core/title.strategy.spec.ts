import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Title } from '@angular/platform-browser';
import { TitleStrategy, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { CloudBaseTitleStrategy } from './title.strategy';

@Component({ template: '' })
class Page {}

describe('CloudBaseTitleStrategy', () => {
  it('keeps the title a page gave itself while only its tab changes', async () => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          { path: 'services/:id', component: Page, title: 'Service · CloudBase' },
          { path: 'auth', component: Page, title: route => `${route.queryParams['mode']} · CloudBase`, runGuardsAndResolvers: 'always' }
        ]),
        { provide: TitleStrategy, useClass: CloudBaseTitleStrategy }
      ]
    });
    const title = TestBed.inject(Title);
    const harness = await RouterTestingHarness.create('/services/1');
    expect(title.getTitle()).toBe('Service · CloudBase');

    title.setTitle('Live · shop · CloudBase');
    await harness.navigateByUrl('/services/1?tab=logs');
    expect(title.getTitle()).toBe('Live · shop · CloudBase');

    await harness.navigateByUrl('/services/2');
    expect(title.getTitle()).toBe('Service · CloudBase');

    await harness.navigateByUrl('/auth?mode=login');
    await harness.navigateByUrl('/auth?mode=register');
    expect(title.getTitle()).toBe('register · CloudBase');
  });
});
