import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Project } from '@core/models';
import { ServiceStateComponent } from '@shared/ui/service-state.component';
import { SourceMarkComponent } from '@shared/ui/source-mark.component';

const SERVICES_SHOWN = 6;

/** One project in the list with the state of its services. */
@Component({
  selector: 'app-project-card',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, ServiceStateComponent, SourceMarkComponent],
  host: { '(document:click)': 'menuOpen.set(false)', '(document:keydown.escape)': 'menuOpen.set(false)' },
  template: `
    <article class="unit" [class.is-archived]="archived()" (click)="open()">
      <div class="unit-label">
        <h3 class="unit-title">
          <a [routerLink]="['/projects', project().id]" (click)="$event.stopPropagation()">{{ project().name }}</a>
        </h3>
        @if (project().description) { <p class="unit-desc">{{ project().description }}</p> }
        <p class="unit-meta">{{ summary() }}</p>
        <div class="project-menu" (click)="$event.stopPropagation()">
          <button
            type="button"
            class="btn btn-ghost btn-sm project-menu-btn"
            aria-label="Project actions"
            [attr.aria-expanded]="menuOpen()"
            (click)="menuOpen.set(!menuOpen())"
          >⋮</button>
          @if (menuOpen()) {
            <div class="project-menu-dropdown panel" (click)="menuOpen.set(false)">
              <button type="button" (click)="edit.emit()">Edit</button>
              <button type="button" (click)="archive.emit(!archived())">{{ archived() ? 'Restore' : 'Archive' }}</button>
              @if (canManage()) { <button type="button" class="danger" (click)="remove.emit()">Delete</button> }
            </div>
          }
        </div>
      </div>
      <ul class="unit-services">
        @for (service of shown(); track service.id) {
          <li class="unit-service">
            <app-source-mark [type]="service.sourceType" />
            <span class="unit-service-name" [title]="service.name">{{ service.name }}</span>
            <app-service-state [service]="service" />
          </li>
        } @empty {
          <li class="unit-none">No services yet. Open the project to add one.</li>
        }
        @if (hidden(); as count) { <li class="unit-none">and {{ count }} more</li> }
      </ul>
    </article>
  `
})
export class ProjectCardComponent {
  readonly project = input.required<Project>();
  readonly canManage = input.required<boolean>();
  readonly edit = output<void>();
  /** True to archive, false to restore. */
  readonly archive = output<boolean>();
  readonly remove = output<void>();

  private readonly router = inject(Router);
  protected readonly menuOpen = signal(false);
  protected readonly archived = computed(() => this.project().status === 'ARCHIVED');
  protected readonly shown = computed(() => this.project().services.slice(0, SERVICES_SHOWN));
  protected readonly hidden = computed(() => this.project().services.length - this.shown().length);
  protected readonly summary = computed(() => {
    const { services } = this.project();
    const running = services.filter(service => service.status === 'RUNNING').length;
    return [
      this.archived() ? 'Archived' : '',
      services.length ? `${running} of ${services.length} running` : ''
    ].filter(Boolean).join(' · ');
  });

  protected open(): void {
    void this.router.navigate(['/projects', this.project().id]);
  }
}
