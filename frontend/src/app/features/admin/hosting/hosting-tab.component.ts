import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActionState } from '@shared/action-state';
import { NoticeComponent } from '@shared/ui/notice.component';
import { AdminApi, HostingSettings } from '../admin-api.service';
import { HOSTING_GROUPS, HostingDraft, HostingField, changesIn, draftOf, secretHint } from './hosting-fields';

/** The addresses and keys the platform itself works with. */
@Component({
  selector: 'app-hosting-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, NoticeComponent],
  template: `
    <div class="panel panel-pad">
      <p class="muted u-mb-12 u-text-13">
        Only the fields you change are saved. Secrets are never shown: leave one blank to keep it.
      </p>
      <app-notice [(notice)]="action.notice" />
      @if (saved(); as settings) {
        <form class="hosting-form" (ngSubmit)="save()">
          @for (group of groups; track group.title) {
            <h3>{{ group.title }}</h3>
            <div class="grid grid-4 admin-filters">
              @for (field of group.fields; track field.key) {
                @switch (field.kind) {
                  @case ('flag') {
                    <div class="field field-end">
                      <label class="inline-check">
                        <input type="checkbox" [name]="field.key" [ngModel]="draft()[field.key]" (ngModelChange)="change(field, $event)" />
                        {{ field.label }}
                      </label>
                    </div>
                  }
                  @case ('secret') {
                    <div class="field">
                      <label [for]="field.key">{{ field.label }} ({{ secretHint(settings, field.key) }})</label>
                      <input
                        type="password"
                        autocomplete="new-password"
                        placeholder="Leave blank to keep"
                        [id]="field.key"
                        [name]="field.key"
                        [ngModel]="draft()[field.key]"
                        (ngModelChange)="change(field, $event)"
                      />
                    </div>
                  }
                  @case ('text') {
                    <div class="field">
                      <label [for]="field.key">{{ field.label }}</label>
                      <input
                        autocomplete="off"
                        [id]="field.key"
                        [name]="field.key"
                        [placeholder]="field.placeholder ?? ''"
                        [ngModel]="draft()[field.key]"
                        (ngModelChange)="change(field, $event)"
                      />
                      @if (field.help) { <small class="muted u-text-13">{{ field.help }}</small> }
                    </div>
                  }
                }
              }
            </div>
          }
          <div class="hosting-actions">
            <button type="submit" class="btn btn-primary" [disabled]="action.busy() || changeCount() === 0">
              {{ action.busy() ? 'Saving…' : 'Save Hosting Settings' }}
            </button>
          </div>
        </form>
      } @else if (action.busy()) {
        <p class="muted">Loading hosting settings…</p>
      }
    </div>
  `
})
export class HostingTabComponent {
  private readonly admin = inject(AdminApi);
  protected readonly groups = HOSTING_GROUPS;
  protected readonly secretHint = secretHint;
  protected readonly action = new ActionState();

  protected readonly saved = signal<HostingSettings | null>(null);
  protected readonly draft = signal<HostingDraft>({});
  private readonly changes = computed(() => {
    const saved = this.saved();
    return saved ? changesIn(this.draft(), saved) : {};
  });
  protected readonly changeCount = computed(() => Object.keys(this.changes()).length);

  constructor() {
    this.action.run(this.admin.hostingSettings(), 'The hosting settings could not be loaded.', settings => this.show(settings));
  }

  protected change(field: HostingField, value: string | boolean): void {
    this.draft.update(draft => ({ ...draft, [field.key]: value }));
  }

  protected save(): void {
    const count = this.changeCount();
    if (count === 0) return;
    this.action.run(this.admin.updateHostingSettings(this.changes()), 'The hosting settings could not be saved.', settings => {
      this.show(settings);
      return `Saved ${count === 1 ? '1 field' : `${count} fields`}. Other settings were left unchanged.`;
    });
  }

  private show(settings: HostingSettings): void {
    this.saved.set(settings);
    this.draft.set(draftOf(settings));
  }
}
