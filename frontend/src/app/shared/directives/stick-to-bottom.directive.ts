import { Directive, ElementRef, afterRenderEffect, inject, input } from '@angular/core';

const NEAR_PX = 40;

/**
 * Keeps a scrolling box at its newest line as {@link appStickToBottom} changes, unless the reader has scrolled up
 * to look at something older.
 */
@Directive({
  selector: '[appStickToBottom]',
  host: { '(scroll)': 'onScroll()' }
})
export class StickToBottomDirective {
  readonly appStickToBottom = input.required<unknown>();

  private readonly box: HTMLElement = inject(ElementRef).nativeElement;
  private following = true;

  constructor() {
    afterRenderEffect(() => {
      this.appStickToBottom();
      if (this.following) this.box.scrollTop = this.box.scrollHeight;
    });
  }

  protected onScroll(): void {
    this.following = this.box.scrollHeight - this.box.scrollTop - this.box.clientHeight < NEAR_PX;
  }
}
