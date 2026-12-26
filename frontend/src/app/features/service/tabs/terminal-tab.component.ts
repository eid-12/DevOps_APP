import { ChangeDetectionStrategy, Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { StickToBottomDirective } from '@shared/directives/stick-to-bottom.directive';
import { ServiceStore } from '../data/service.store';
import { TerminalSession } from '../data/terminal-session';
import { terminalShortcuts } from '../data/terminal-shortcuts';

@Component({
  selector: 'app-terminal-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, StickToBottomDirective],
  template: `
    @if (store.service(); as service) {
      <section class="panel svc-panel term-panel">
        <div class="svc-panel-head">
          <h3>Terminal</h3>
          <span class="muted mono u-text-12">{{ service.name }}</span>
        </div>
        @if (!session.available()) {
          <div class="pill pill-amber u-mb-12">The service is not running. Deploy it to open a terminal.</div>
        }
        <div class="term-console" [appStickToBottom]="session.lines()" (click)="focusInput()">
          <div class="term-line term-system">Commands run inside your container, one at a time. Type "help" for examples.</div>
          @for (line of session.lines(); track $index) {
            <div class="term-line term-{{ line.type }}">{{ line.text }}</div>
          }
          <form class="term-input-row" (ngSubmit)="submit()">
            <span class="term-prompt" aria-hidden="true">$</span>
            <input
              #commandInput
              class="term-input"
              name="command"
              aria-label="Command to run in the container"
              placeholder="Type a command, for example help"
              autocomplete="off"
              autocapitalize="off"
              spellcheck="false"
              [(ngModel)]="command"
              [readonly]="session.busy()"
              [disabled]="!session.available()"
            />
          </form>
        </div>
        <div class="term-hints">
          @for (shortcut of shortcuts(); track shortcut.label) {
            <button
              type="button"
              class="term-chip"
              [title]="shortcut.command"
              [disabled]="!session.available() || session.busy()"
              (click)="session.run(shortcut.command)"
            >{{ shortcut.label }}</button>
          }
        </div>
      </section>
    }
  `
})
export class TerminalTabComponent {
  protected readonly store = inject(ServiceStore);
  protected readonly session = inject(TerminalSession);
  private readonly input = viewChild<ElementRef<HTMLInputElement>>('commandInput');

  protected readonly command = signal('');
  protected readonly shortcuts = computed(() => {
    const service = this.store.service();
    return service ? terminalShortcuts(service) : [];
  });

  protected submit(): void {
    if (this.session.busy()) return;
    this.session.run(this.command());
    this.command.set('');
  }

  /** A click anywhere in the console types into it, unless the reader is selecting text. */
  protected focusInput(): void {
    if (!getSelection()?.toString()) this.input()?.nativeElement.focus();
  }
}
