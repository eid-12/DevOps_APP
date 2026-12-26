import { ChangeDetectionStrategy, Component, computed, input, model } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { SelectModule } from 'primeng/select';

export interface SelectOption<T extends string = string> {
  value: T;
  label: string;
  hint?: string;
  /** A PrimeIcons class. */
  icon?: string;
  /** Two or three letters shown in place of an icon. */
  mark?: string;
  /** A short fact at the end of the line. */
  tag?: string;
}

/** The one dropdown of the site: a list of options with an icon or mark, an explanation and a fact each. */
@Component({
  selector: 'app-select',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, SelectModule],
  template: `
    <p-select
      optionLabel="label"
      optionValue="value"
      appendTo="body"
      panelStyleClass="cb-env-panel"
      [styleClass]="compact() ? 'cb-env-dropdown cb-select-compact' : 'cb-env-dropdown w-full'"
      [style]="compact() ? null : { width: '100%' }"
      [ariaLabel]="label()"
      [options]="options()"
      [(ngModel)]="value"
      [placeholder]="placeholder()"
      [disabled]="disabled()"
      [filter]="search()"
      filterBy="label,hint"
      filterPlaceholder="Search…"
    >
      <ng-template pTemplate="selectedItem">
        @if (selected(); as option) {
          <div class="cb-env-selected flex align-items-center gap-2">
            @if (option.mark) { <span class="cb-runtime-badge">{{ option.mark }}</span> }
            @if (option.icon) { <i [class]="option.icon" aria-hidden="true"></i> }
            <span class="cb-env-selected-label">{{ option.label }}</span>
            @if (option.tag) { <span class="cb-env-tag">{{ option.tag }}</span> }
          </div>
        }
      </ng-template>
      <ng-template pTemplate="item" let-option>
        <div class="cb-env-option flex align-items-center gap-2 w-full">
          @if (option.mark) { <span class="cb-runtime-badge">{{ option.mark }}</span> }
          @if (option.icon) { <span class="cb-env-icon-wrap"><i [class]="option.icon" aria-hidden="true"></i></span> }
          <div class="cb-env-option-text">
            <span class="cb-env-option-title">{{ option.label }}</span>
            @if (option.hint) { <small class="cb-env-option-hint">{{ option.hint }}</small> }
          </div>
          @if (option.tag) { <span class="cb-env-tag">{{ option.tag }}</span> }
        </div>
      </ng-template>
    </p-select>
  `
})
export class SelectComponent<T extends string = string> {
  /** What is being chosen, for screen readers. */
  readonly label = input.required<string>();
  readonly options = input.required<SelectOption<T>[]>();
  readonly value = model.required<T>();
  readonly placeholder = input('Select…');
  readonly disabled = input(false);
  readonly compact = input(false);
  readonly search = input(false);

  protected readonly selected = computed(() => this.options().find(option => option.value === this.value()));
}
