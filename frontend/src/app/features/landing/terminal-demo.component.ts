import { ChangeDetectionStrategy, Component, DestroyRef, afterNextRender, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { concat, take, tap, timer } from 'rxjs';

const COMMAND = 'git push origin main';
const OUTPUT = [
  { text: 'GitHub Actions → building image...', tone: '' },
  { text: '✓ Published ghcr.io/you/portfolio:3f9c2a1', tone: 'success' },
  { text: '✓ Webhook received → deploy queued', tone: 'success' },
  { text: '✓ Container started on an isolated network', tone: 'success' },
  { text: '✓ HTTPS live → cloudbase8472.cloudbase.website', tone: 'success' },
  { text: '══ Deploy succeeded ══', tone: 'highlight' }
];

const START_MS = 600;
const KEY_MS = 45;
const LINE_MS = 500;

/**
 * A terminal that types one push and shows what it sets off. An example, not live data, so it is hidden from screen
 * readers. Someone who asked for less motion sees the finished screen at once.
 */
@Component({
  selector: 'app-terminal-demo',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="terminal" aria-hidden="true" dir="ltr">
      <div class="terminal-bar">
        <span class="terminal-dot red"></span><span class="terminal-dot yellow"></span><span class="terminal-dot green"></span>
        <span class="terminal-title">bash — ~/portfolio</span>
      </div>
      <div class="terminal-body">
        <div><span class="prompt">you&#64;laptop:~/portfolio$</span>&ngsp;<span class="cmd">{{ typed() }}</span><span class="cursor">▊</span></div>
        @for (line of shown(); track line.text) {
          <div [class]="line.tone">{{ line.text }}</div>
        }
      </div>
    </div>
  `
})
export class TerminalDemoComponent {
  private readonly characters = signal(0);
  private readonly lines = signal(0);
  protected readonly typed = computed(() => COMMAND.slice(0, this.characters()));
  protected readonly shown = computed(() => OUTPUT.slice(0, this.lines()));

  private readonly destroyRef = inject(DestroyRef);

  constructor() {
    afterNextRender(() => this.play());
  }

  private play(): void {
    if (matchMedia('(prefers-reduced-motion: reduce)').matches) {
      this.characters.set(COMMAND.length);
      this.lines.set(OUTPUT.length);
      return;
    }
    const type = timer(START_MS, KEY_MS).pipe(take(COMMAND.length), tap(i => this.characters.set(i + 1)));
    const answer = timer(LINE_MS, LINE_MS).pipe(take(OUTPUT.length), tap(i => this.lines.set(i + 1)));
    concat(type, answer).pipe(takeUntilDestroyed(this.destroyRef)).subscribe();
  }
}
