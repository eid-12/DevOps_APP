import { ChangeDetectionStrategy, Component, model } from '@angular/core';
import { EnvironmentVariable } from '@core/models';
import { mergeVariables, readEnvFile } from '@shared/env-file';

/** The variables of a service that is being created. */
@Component({
  selector: 'app-new-variables',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="env-section">
      <div class="env-header">
        <span>Environment variables</span>
        <button type="button" class="btn btn-ghost btn-sm" (click)="add()">+ Add</button>
      </div>
      @for (row of rows(); track $index; let i = $index) {
        <div class="env-row">
          <input placeholder="KEY" aria-label="Variable name" autocomplete="off" spellcheck="false" [value]="row.key" (input)="edit(i, { key: text($event) })" (paste)="paste($event)" />
          <input
            placeholder="value"
            aria-label="Variable value"
            autocomplete="off"
            spellcheck="false"
            [type]="row.isSecret ? 'password' : 'text'"
            [value]="row.value"
            (input)="edit(i, { value: text($event) })"
          />
          <button type="button" class="btn btn-ghost btn-sm danger" aria-label="Remove variable" (click)="remove(i)">✕</button>
        </div>
      }
      <p class="empty-sub u-m-0">
        {{ rows().length ? 'You can paste a whole .env file into a KEY field.' : 'Optional. Values your app reads when it starts.' }}
      </p>
    </div>
  `
})
export class NewVariablesComponent {
  readonly rows = model.required<EnvironmentVariable[]>();

  protected add(): void {
    this.rows.update(rows => [...rows, { key: '', value: '', isSecret: false }]);
  }

  protected edit(index: number, patch: Partial<EnvironmentVariable>): void {
    this.rows.update(rows => rows.map((row, i) => (i === index ? { ...row, ...patch } : row)));
  }

  protected remove(index: number): void {
    this.rows.update(rows => rows.filter((_, i) => i !== index));
  }

  protected paste(event: ClipboardEvent): void {
    const variables = readEnvFile(event.clipboardData?.getData('text') ?? '');
    if (!variables.length) return;
    event.preventDefault();
    this.rows.update(rows => mergeVariables(rows, variables));
  }

  protected text(event: Event): string {
    return (event.target as HTMLInputElement).value;
  }
}

/** What is sent: rows without a name are left out. */
export function namedVariables(rows: EnvironmentVariable[]): EnvironmentVariable[] {
  return rows.map(row => ({ ...row, key: row.key.trim() })).filter(row => row.key);
}
