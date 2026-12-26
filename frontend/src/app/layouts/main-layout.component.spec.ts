import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideRouter } from '@angular/router';
import { MessageService } from 'primeng/api';
import { MainLayoutComponent } from './main-layout.component';

describe('MainLayoutComponent', () => {
  afterEach(() => vi.useRealTimers());

  it('shows the current year without anyone changing it', () => {
    vi.useFakeTimers({ now: new Date('2031-05-01T12:00:00Z') });
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(), MessageService] });
    const page = TestBed.createComponent(MainLayoutComponent);
    page.detectChanges();
    expect(page.nativeElement.querySelector('.footer-copy').textContent).toContain('© 2031 CloudBase');
  });
});
