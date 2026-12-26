import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, output, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { SaveSharedVariableRequest, Service, SharedVariable } from '@core/models';
import { SOURCE_LABELS } from '@shared/service-info';

/** Adds or changes one variable of the project and chooses the services that get it. */
@Component({
  selector: 'app-shared-variable-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule],
  template: `
    <form class="shared-var-editor panel" [formGroup]="form" (ngSubmit)="submit()">
      <div class="shared-var-grid">
        <div class="field">
          <label for="shared-key">Key</label>
          <input id="shared-key" class="mono" formControlName="key" placeholder="DATABASE_URL" autocomplete="off" spellcheck="false" />
        </div>
        <div class="field">
          <label for="shared-value">Value</label>
          <div class="shared-value-row">
            <input
              id="shared-value"
              class="mono"
              formControlName="value"
              placeholder="value"
              autocomplete="off"
              spellcheck="false"
              [type]="form.controls.isSecret.value && !revealed() ? 'password' : 'text'"
            />
            @if (form.controls.isSecret.value) {
              <button type="button" class="btn btn-ghost btn-sm" (click)="revealed.set(!revealed())">{{ revealed() ? 'Hide' : 'Show' }}</button>
            }
          </div>
        </div>
      </div>
      <label class="toggle-field u-mt-10"><input type="checkbox" formControlName="isSecret" /><span>Secret (hide the value)</span></label>

      <div class="shared-services-block">
        <div class="shared-services-head">
          <span>Services that get it</span>
          <button type="button" class="btn btn-ghost btn-sm" (click)="toggleAll()">{{ all() ? 'Clear all' : 'Select all' }}</button>
        </div>
        <div class="shared-service-chips">
          @for (service of services(); track service.id) {
            <label class="shared-service-chip" [class.selected]="chosen().has(service.id)">
              <input type="checkbox" [checked]="chosen().has(service.id)" (change)="toggle(service.id)" />
              <span>{{ service.name }}</span>
              <small>{{ sourceLabels[service.sourceType] }}</small>
            </label>
          } @empty {
            <p class="muted muted-tight">No services in this project yet.</p>
          }
        </div>
      </div>

      <div class="modal-actions u-mt-16">
        <button type="button" class="btn btn-ghost" (click)="cancelled.emit()" [disabled]="busy()">Cancel</button>
        <button type="submit" class="btn btn-primary" [disabled]="busy() || form.invalid">
          {{ busy() ? 'Saving…' : variable() ? 'Save Variable' : 'Create Variable' }}
        </button>
      </div>
    </form>
  `
})
export class SharedVariableFormComponent implements OnInit {
  /** The variable to change; none adds a new one. */
  readonly variable = input<SharedVariable | null>(null);
  readonly services = input.required<Service[]>();
  readonly busy = input.required<boolean>();
  readonly submitted = output<SaveSharedVariableRequest>();
  readonly cancelled = output<void>();

  protected readonly sourceLabels = SOURCE_LABELS;
  protected readonly form = inject(NonNullableFormBuilder).group({
    key: ['', [Validators.required, Validators.pattern(/\S/)]],
    value: '',
    isSecret: false
  });
  protected readonly revealed = signal(false);
  protected readonly chosen = signal<ReadonlySet<string>>(new Set());
  protected readonly all = computed(() => {
    const services = this.services();
    return services.length > 0 && services.every(service => this.chosen().has(service.id));
  });

  ngOnInit(): void {
    const variable = this.variable();
    if (!variable) return;
    this.form.patchValue(variable);
    this.form.controls.key.disable(); // services refer to it by its key
    this.chosen.set(new Set(variable.serviceIds));
  }

  protected toggle(serviceId: string): void {
    this.chosen.update(chosen => {
      const next = new Set(chosen);
      if (!next.delete(serviceId)) next.add(serviceId);
      return next;
    });
  }

  protected toggleAll(): void {
    this.chosen.set(new Set(this.all() ? [] : this.services().map(service => service.id)));
  }

  protected submit(): void {
    if (this.form.invalid || this.busy()) return;
    const { key, value, isSecret } = this.form.getRawValue();
    this.submitted.emit({ id: this.variable()?.id, key: key.trim(), value, isSecret, serviceIds: [...this.chosen()] });
  }
}
