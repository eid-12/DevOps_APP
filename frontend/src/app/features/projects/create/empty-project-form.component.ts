import { ChangeDetectionStrategy, Component, OnInit, inject, input, output } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { CreateProjectRequest } from '@core/models';
import { slugify } from '@shared/slug';
import { FormActionsComponent } from './form-actions.component';
import { suggestedName } from './source-prompt';

/** A project without services yet. */
@Component({
  selector: 'app-empty-project-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormActionsComponent, ReactiveFormsModule],
  template: `
    <p class="modal-desc">Create the project now and add its services later.</p>
    <form [formGroup]="form" (ngSubmit)="submit()">
      <div class="field field-gap">
        <label for="project-name">Project name</label>
        <input id="project-name" formControlName="name" placeholder="my-project" autocomplete="off" cdkFocusInitial />
      </div>
      <div class="field field-gap-lg">
        <label for="project-description">Description <span class="muted">(optional)</span></label>
        <input id="project-description" formControlName="description" placeholder="What is this project for?" />
      </div>
      <app-form-actions label="Create Project" [busy]="busy()" [invalid]="form.invalid" (cancelled)="cancelled.emit()" />
    </form>
  `
})
export class EmptyProjectFormComponent implements OnInit {
  readonly prompt = input('');
  readonly busy = input.required<boolean>();
  readonly submitted = output<CreateProjectRequest>();
  readonly cancelled = output<void>();

  protected readonly form = inject(NonNullableFormBuilder).group({
    name: ['', [Validators.required, Validators.pattern(/[a-z0-9]/i)]],
    description: ''
  });

  ngOnInit(): void {
    this.form.patchValue({ name: suggestedName(this.prompt()) });
  }

  protected submit(): void {
    if (this.form.invalid || this.busy()) return;
    const { name, description } = this.form.getRawValue();
    this.submitted.emit({ name: slugify(name), description: description.trim() });
  }
}
