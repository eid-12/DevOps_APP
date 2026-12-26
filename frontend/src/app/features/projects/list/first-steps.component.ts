import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { FirstStep } from './first-steps';

@Component({
  selector: 'app-first-steps',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink],
  template: `
    <section class="panel first-steps" aria-labelledby="first-steps-title">
      <div class="first-steps-head">
        <div>
          <h2 id="first-steps-title">Getting started</h2>
          <p>{{ doneCount() }} of {{ steps().length }} done</p>
        </div>
        <button type="button" class="btn btn-ghost btn-sm" (click)="dismissed.emit()">Dismiss</button>
      </div>
      <ol class="first-steps-list">
        @for (step of steps(); track step.title; let i = $index) {
          <li [class.done]="step.done">
            <span class="first-steps-mark" aria-hidden="true">{{ step.done ? '✓' : i + 1 }}</span>
            <span class="first-steps-text">{{ step.title }}<small>{{ step.hint }}</small></span>
            @if (step.done) {
              <span class="sr-only">Done</span>
            } @else {
              @switch (step.action) {
                @case ('connect') { <a routerLink="/account" fragment="github-connect" class="btn btn-ghost btn-sm">{{ step.actionLabel }}</a> }
                @case ('help') { <a routerLink="/help" class="btn btn-ghost btn-sm">{{ step.actionLabel }}</a> }
                @case ('create') {
                  <button type="button" class="btn btn-ghost btn-sm" (click)="create.emit()" [disabled]="!canCreate()">{{ step.actionLabel }}</button>
                }
              }
            }
          </li>
        }
      </ol>
    </section>
  `
})
export class FirstStepsComponent {
  readonly steps = input.required<FirstStep[]>();
  readonly canCreate = input.required<boolean>();
  readonly create = output<void>();
  readonly dismissed = output<void>();

  protected readonly doneCount = computed(() => this.steps().filter(step => step.done).length);
}
