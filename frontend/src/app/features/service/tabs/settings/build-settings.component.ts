import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';
import { SettingsForm } from '../../data/settings-form';
import { SaveButtonComponent } from './save-button.component';

@Component({
  selector: 'app-build-settings',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, SaveButtonComponent],
  template: `
    <form [formGroup]="settings.source" (ngSubmit)="settings.saveSource()">
      <h3>Build</h3>
      <div class="field">
        <label for="service-root">Root directory</label>
        <input id="service-root" formControlName="rootDirectory" placeholder="backend (empty for the whole repository)" autocomplete="off" />
        <p class="empty-sub empty-hint">For repositories that hold more than one app.</p>
      </div>
      <div class="field">
        <label for="service-build">Build command</label>
        <input id="service-build" class="u-mono-input" formControlName="buildCommand" placeholder="npm run build (optional)" autocomplete="off" spellcheck="false" />
      </div>
      <app-save-button [invalid]="settings.source.invalid" (save)="settings.saveSource()" />
    </form>
  `
})
export class BuildSettingsComponent {
  protected readonly settings = inject(SettingsForm);
}
