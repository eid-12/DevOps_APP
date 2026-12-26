import { Injectable, computed, inject, signal } from '@angular/core';
import { finalize } from 'rxjs';
import { friendlyApiMessage } from '@core/friendly-error';
import { ProjectsApi } from '@core/projects-api.service';
import { ServiceStore } from './service.store';

export interface TerminalLine {
  type: 'input' | 'output' | 'error';
  text: string;
}

/** What the API answers to "clear". */
const CLEAR = '__CLEAR__';

/** Commands run in the service's container and what they printed; kept by the page so another tab does not lose it. */
@Injectable()
export class TerminalSession {
  private readonly api = inject(ProjectsApi);
  private readonly store = inject(ServiceStore);

  readonly lines = signal<TerminalLine[]>([]);
  readonly busy = signal(false);
  readonly available = computed(() => this.store.service()?.status === 'RUNNING');

  run(input: string): void {
    const command = input.trim();
    const service = this.store.service();
    if (!command || !service || this.busy() || !this.available()) return;
    this.print({ type: 'input', text: `$ ${command}` });
    this.busy.set(true);
    this.api.runCommand(service.id, command).pipe(finalize(() => this.busy.set(false))).subscribe({
      next: output => {
        if (output.includes(CLEAR)) this.lines.set([]);
        else this.print(...output.map(toLine));
      },
      error: error => this.print({
        type: 'error',
        text: friendlyApiMessage(error, 'The terminal is not available. Deploy the service first.')
      })
    });
  }

  private print(...lines: TerminalLine[]): void {
    this.lines.update(shown => [...shown, ...lines]);
  }
}

function toLine(text: string): TerminalLine {
  return { type: /^(error|sh):/.test(text) ? 'error' : 'output', text };
}
