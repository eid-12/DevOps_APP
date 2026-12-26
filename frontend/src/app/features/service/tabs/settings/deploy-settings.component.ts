import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';
import { SettingsForm } from '../../data/settings-form';
import { SaveButtonComponent } from './save-button.component';

@Component({
  selector: 'app-deploy-settings',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, SaveButtonComponent],
  template: `
    <form [formGroup]="settings.source" (ngSubmit)="settings.saveSource()">
      <h3>Deploy</h3>
      <div class="field">
        <label for="service-health">Health check path</label>
        <input id="service-health" formControlName="healthcheckPath" placeholder="/health (optional)" autocomplete="off" />
      </div>
      <div class="field">
        <label for="service-restart">Restart policy</label>
        <select id="service-restart" formControlName="restartPolicy">
          <option value="unless-stopped">Always, unless stopped</option>
          <option value="on-failure">Only after a failure</option>
        </select>
      </div>
      @if (settings.source.controls.restartPolicy.value === 'on-failure') {
        <div class="field">
          <label for="service-retries">Restart attempts</label>
          <input id="service-retries" type="number" formControlName="restartRetries" min="1" max="50" />
        </div>
      }
      <app-save-button [invalid]="settings.source.invalid" (save)="settings.saveSource()" />
    </form>
  `
})
export class DeploySettingsComponent {
  protected readonly settings = inject(SettingsForm);
}
