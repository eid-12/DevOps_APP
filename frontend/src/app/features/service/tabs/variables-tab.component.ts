import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { readEnvFile } from '@shared/env-file';
import { ServiceStore } from '../data/service.store';
import { variableReferences } from '../data/variable-references';
import { VariablesDraft } from '../data/variables-draft';

@Component({
  selector: 'app-variables-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink],
  host: { '(document:click)': 'pickerOpen.set(false)', '(document:keydown.escape)': 'pickerOpen.set(false)' },
  template: `
    <section class="panel svc-panel">
      <div class="svc-panel-head">
        <div>
          <h3>Environment Variables</h3>
          <p class="muted u-text-12 u-mt-4">Values your app reads when it starts. Changes apply on the next deploy.</p>
          <p class="muted u-text-12 u-mt-4">To add many at once, paste a whole .env file into a KEY field.</p>
        </div>
        <div class="var-head-actions">
          <span class="sync-chip {{ draft.state().tone }}">{{ draft.state().label }}</span>
          <button type="button" class="btn btn-ghost btn-sm" (click)="add()" [disabled]="!store.canManage()">+ Add</button>
        </div>
      </div>

      <div class="inherited-vars panel">
        <div class="inherited-vars-head">
          <h4>Inherited from Project</h4>
          <a class="btn btn-ghost btn-sm" [routerLink]="['/projects', store.project()?.id]" [queryParams]="{ tab: 'variables' }">Manage →</a>
        </div>
        <div class="inherited-var-list">
          @for (variable of inherited(); track variable.id) {
            <div class="inherited-var-row">
              <code class="mono">{{ variable.key }}</code>
              <span class="inherited-var-val mono">{{ variable.isSecret ? '••••••••' : variable.value }}</span>
              @if (variable.isSecret) { <span class="pill pill-amber">Secret</span> }
            </div>
          } @empty {
            <p class="muted muted-tight">This service uses no variables of the project. Attach them under the project’s variables.</p>
          }
        </div>
      </div>

      <div class="svc-vars-block">
        <div class="svc-vars-head">
          <h4>Service variables</h4>
          <div class="ref-picker-wrap" (click)="$event.stopPropagation()">
            <button
              type="button"
              class="btn btn-ghost btn-sm"
              [attr.aria-expanded]="pickerOpen()"
              [disabled]="!store.canManage()"
              (click)="pickerOpen.set(!pickerOpen())"
            >Insert reference</button>
            @if (pickerOpen()) {
              <div class="ref-picker panel">
                <p class="ref-picker-title">Use a value from elsewhere in the project</p>
                @for (option of references(); track option.template) {
                  <button type="button" class="ref-picker-item" (click)="insert(option.template)">
                    <code class="mono">{{ option.template }}</code>
                    <span class="muted">{{ option.hint }}</span>
                  </button>
                } @empty {
                  <p class="muted u-m-0 u-p-8 u-text-12">The project has no other values yet.</p>
                }
              </div>
            }
          </div>
        </div>

        <div class="var-list">
          @for (row of draft.rows(); track $index; let i = $index) {
            <div class="var-row" [class.is-secret]="row.isSecret" [class.var-row-focused]="pickerOpen() && target() === i">
              <input
                aria-label="Variable name"
                placeholder="KEY"
                autocomplete="off"
                spellcheck="false"
                [ngModel]="row.key"
                (ngModelChange)="draft.edit(i, { key: $event })"
                (focus)="target.set(i)"
                (paste)="paste($event)"
              />
              <div class="var-value-wrap">
                <input
                  aria-label="Variable value"
                  autocomplete="off"
                  spellcheck="false"
                  [placeholder]="valueHint"
                  [type]="row.isSecret && !revealed().has(i) ? 'password' : 'text'"
                  [ngModel]="row.value"
                  (ngModelChange)="draft.edit(i, { value: $event })"
                  (focus)="target.set(i)"
                />
              </div>
              <label class="toggle-inline">
                <input type="checkbox" [ngModel]="row.isSecret" (ngModelChange)="draft.edit(i, { isSecret: $event })" /> Secret
              </label>
              @if (row.isSecret) {
                <button type="button" class="btn btn-ghost btn-sm" (click)="toggleReveal(i)">{{ revealed().has(i) ? 'Hide' : 'Show' }}</button>
              }
              <button type="button" class="btn btn-ghost btn-sm danger" aria-label="Remove variable" (click)="remove(i)">✕</button>
            </div>
          } @empty {
            <p class="muted">No variables yet. Press Add, or insert a reference to another service.</p>
          }
        </div>
      </div>

      <div class="modal-actions u-mt-16">
        <button type="button" class="btn btn-primary" (click)="draft.save()" [disabled]="store.saving() || !store.canManage() || !draft.dirty()">
          {{ store.saving() ? 'Saving…' : 'Save Variables' }}
        </button>
        @if (store.service()?.envPendingDeploy) {
          <button type="button" class="btn btn-ghost" (click)="store.deploy()" [disabled]="!store.canDeploy()">Redeploy to apply</button>
        }
      </div>
    </section>
  `
})
export class VariablesTabComponent {
  protected readonly store = inject(ServiceStore);
  protected readonly draft = inject(VariablesDraft);

  protected readonly valueHint = 'value or ${{Service.KEY}}';
  protected readonly pickerOpen = signal(false);
  /** The row a reference goes into: the last one the user was in. */
  protected readonly target = signal(0);
  protected readonly revealed = signal<ReadonlySet<number>>(new Set());

  protected readonly inherited = computed(() => {
    const id = this.store.service()?.id ?? '';
    return this.store.project()?.sharedVariables.filter(variable => variable.serviceIds.includes(id)) ?? [];
  });
  protected readonly references = computed(() => {
    const project = this.store.project();
    const service = this.store.service();
    return project && service ? variableReferences(project, service.id) : [];
  });

  protected add(): void {
    this.target.set(this.draft.add());
  }

  /** Several lines, or one with its value, become rows of their own; an ordinary name is pasted as usual. */
  protected paste(event: ClipboardEvent): void {
    const variables = readEnvFile(event.clipboardData?.getData('text') ?? '');
    if (!variables.length) return;
    event.preventDefault();
    this.draft.addAll(variables);
    this.revealed.set(new Set());
  }

  protected remove(index: number): void {
    this.draft.remove(index);
    this.revealed.set(new Set()); // rows moved up: which ones were shown no longer fits
  }

  protected insert(template: string): void {
    if (!this.draft.rows()[this.target()]) this.add();
    const index = this.target();
    this.draft.edit(index, { value: this.draft.rows()[index].value + template });
    this.pickerOpen.set(false);
  }

  protected toggleReveal(index: number): void {
    this.revealed.update(shown => {
      const next = new Set(shown);
      if (!next.delete(index)) next.add(index);
      return next;
    });
  }
}
