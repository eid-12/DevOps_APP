import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, output, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { CreateServiceRequest, DatabaseType } from '@core/models';
import { DATABASE_PRESETS } from '@shared/database-presets';
import { DATABASE_OPTIONS } from '@shared/select-options';
import { SelectComponent } from '@shared/ui/select.component';
import { FormActionsComponent } from './form-actions.component';
import { NEW_SERVICE_QUOTA } from './new-service-quota';
import { freeName, suggestedName } from './source-prompt';

/** A new database. Its data is always kept on a volume, where the engine expects it. */
@Component({
  selector: 'app-database-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormActionsComponent, ReactiveFormsModule, SelectComponent],
  template: `
    <form class="add-service-form" [formGroup]="form" (ngSubmit)="submit()">
      <div class="field">
        <span class="field-label">Engine</span>
        <app-select label="Engine" [options]="engines" [value]="engine()" (valueChange)="choose($event)" />
        <p class="empty-sub empty-hint">{{ preset().hint }}</p>
      </div>
      <div class="field">
        <label for="new-name">Service name</label>
        <input id="new-name" formControlName="name" placeholder="my-service" autocomplete="off" cdkFocusInitial />
      </div>
      <div class="field">
        <label for="new-storage">Storage (GB)</label>
        <input id="new-storage" type="number" formControlName="storageGb" min="1" max="50" />
        <p class="empty-sub empty-hint">Your data is kept between restarts and deploys.</p>
      </div>
      <app-form-actions label="Add service" [busy]="busy()" [invalid]="form.invalid" (cancelled)="cancelled.emit()" />
    </form>
  `
})
export class DatabaseFormComponent implements OnInit {
  readonly prompt = input('');
  /** Names of the project's other services: a suggested name is none of them. */
  readonly taken = input<string[]>([]);
  readonly busy = input.required<boolean>();
  readonly submitted = output<CreateServiceRequest>();
  readonly cancelled = output<void>();

  protected readonly engines = DATABASE_OPTIONS;
  protected readonly engine = signal<DatabaseType>('POSTGRESQL');
  protected readonly preset = computed(() => DATABASE_PRESETS[this.engine()]);
  protected readonly form = inject(NonNullableFormBuilder).group({
    name: ['', [Validators.required, Validators.pattern(/\S/)]],
    storageGb: [NEW_SERVICE_QUOTA.storageGb, [Validators.required, Validators.min(1), Validators.max(50)]]
  });

  ngOnInit(): void {
    this.form.patchValue({ name: freeName(suggestedName(this.prompt()) || this.preset().name, this.taken()) });
  }

  protected choose(engine: DatabaseType): void {
    const name = this.form.controls.name;
    const suggested = !name.value.trim() || name.value === freeName(this.preset().name, this.taken());
    this.engine.set(engine);
    if (suggested) name.setValue(freeName(this.preset().name, this.taken()));
  }

  protected submit(): void {
    if (this.form.invalid || this.busy()) return;
    const { name, storageGb } = this.form.getRawValue();
    const { port, mountPath } = this.preset();
    this.submitted.emit({
      name: name.trim(),
      sourceType: 'DATABASE',
      sourceDetails: { dbType: this.engine(), serviceName: name.trim(), containerPort: port },
      envVars: [],
      quota: { ...NEW_SERVICE_QUOTA, storageGb },
      volume: { mountPath, sizeGb: storageGb }
    });
  }
}
