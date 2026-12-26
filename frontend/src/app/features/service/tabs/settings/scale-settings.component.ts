import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';
import { SettingsForm } from '../../data/settings-form';
import { SaveButtonComponent } from './save-button.component';

@Component({
  selector: 'app-scale-settings',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, SaveButtonComponent],
  template: `
    <form [formGroup]="settings.scale" (ngSubmit)="settings.saveScale()">
      <h3>Scale</h3>
      <div class="settings-grid">
        <div class="field">
          <label for="service-memory">Memory (MB)</label>
          <input id="service-memory" type="number" formControlName="memoryMb" min="128" step="128" />
        </div>
        <div class="field">
          <label for="service-cpu">CPU (1000 is one core)</label>
          <input id="service-cpu" type="number" formControlName="cpuMilli" min="100" step="100" />
        </div>
        <div class="field">
          <label for="service-storage">Storage (GB)</label>
          <input id="service-storage" type="number" formControlName="storageGb" min="0" />
        </div>
      </div>
      <label class="toggle-field u-mt-14 u-mb-14">
        <input type="checkbox" formControlName="useVolume" /><span>Keep files between deploys (volume)</span>
      </label>
      @if (settings.scale.controls.useVolume.value) {
        <div class="settings-grid">
          <div class="field">
            <label for="service-mount">Folder to keep</label>
            <input id="service-mount" formControlName="volumePath" placeholder="/data" />
          </div>
          <div class="field">
            <label for="service-volume">Volume size (GB)</label>
            <input id="service-volume" type="number" formControlName="volumeSizeGb" min="1" />
          </div>
        </div>
      }
      <app-save-button [invalid]="settings.scale.invalid" (save)="settings.saveScale()" />
    </form>
  `
})
export class ScaleSettingsComponent {
  protected readonly settings = inject(SettingsForm);
}
