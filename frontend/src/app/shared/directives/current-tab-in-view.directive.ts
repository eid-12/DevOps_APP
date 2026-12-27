import { Directive, ElementRef, afterRenderEffect, inject, input } from '@angular/core';

/** On a row of tabs that is wider than the screen: brings the open one ({@link appCurrentTabInView}) into view. */
@Directive({ selector: '[appCurrentTabInView]' })
export class CurrentTabInViewDirective {
  readonly appCurrentTabInView = input.required<string>();
  private readonly row: HTMLElement = inject(ElementRef).nativeElement;

  constructor() {
    afterRenderEffect(() => {
      this.appCurrentTabInView();
      const tab = this.row.querySelector<HTMLElement>('[aria-current="page"]');
      if (!tab) return;
      // Moves the row only: scrollIntoView could move the page as well.
      const centre = tab.offsetLeft - this.row.offsetLeft - (this.row.clientWidth - tab.offsetWidth) / 2;
      this.row.scrollLeft = centre;
    });
  }
}
