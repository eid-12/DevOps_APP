import { ChangeDetectionStrategy, Component, ElementRef, OnInit, computed, effect, inject, input, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { AuthService } from '@core/auth.service';
import { Project } from '@core/models';
import { PlanService } from '@core/plan.service';
import { SelectComponent, SelectOption } from '@shared/ui/select.component';
import { CreateDialogComponent } from '../create/create-dialog.component';
import { DeleteProjectDialogComponent } from '../dialogs/delete-project-dialog.component';
import { ProjectSettingsDialogComponent } from '../dialogs/project-settings-dialog.component';
import { firstSteps } from './first-steps';
import { FirstStepsComponent } from './first-steps.component';
import { ProjectCardComponent } from './project-card.component';
import { ProjectsStore } from './projects.store';
import { UsageTotalsComponent } from './usage-totals.component';

type SortBy = 'name' | 'status';

const SORT_OPTIONS: SelectOption<SortBy>[] = [
  { label: 'Sort by: Name', value: 'name', icon: 'pi pi-sort-alpha-down' },
  { label: 'Sort by: Status', value: 'status', icon: 'pi pi-chart-bar' }
];

/** The user's projects: the first page after signing in. */
@Component({
  selector: 'app-projects-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [ProjectsStore],
  imports: [
    CreateDialogComponent,
    DeleteProjectDialogComponent,
    FirstStepsComponent,
    FormsModule,
    ProjectCardComponent,
    ProjectSettingsDialogComponent,
    RouterLink,
    SelectComponent,
    UsageTotalsComponent
  ],
  host: { '(document:keydown.control.k)': 'focusSearch($event)', '(document:keydown.meta.k)': 'focusSearch($event)' },
  template: `
    <div class="page">
      <div class="container">
        <header class="page-top">
          <div>
            <h1 class="page-title">Projects</h1>
            <p class="page-sub">Every app and database you run, grouped by project</p>
          </div>
          <div class="page-actions">
            <div class="search">
              <input #search type="search" placeholder="Search projects" aria-label="Search projects" [(ngModel)]="query" />
              <kbd class="search-kbd" aria-hidden="true">Ctrl K</kbd>
            </div>
            <button type="button" class="btn btn-primary" (click)="creating.set(true)" [disabled]="!canCreate()">New project</button>
          </div>
        </header>

        @if (store.error()) {
          <div class="pill pill-red notice" role="alert">{{ store.error() }}</div>
        }
        @if (suspended()) {
          <div class="pill pill-red notice">Your account is suspended. You cannot deploy or manage projects.</div>
        } @else if (!canManage()) {
          <div class="pill pill-indigo notice" role="status">
            <strong>Your account is waiting for approval.</strong>
            An admin enables deploys for new accounts, usually soon. Meanwhile you can connect GitHub and look around.
          </div>
        }
        @if (showSteps()) {
          <app-first-steps [steps]="steps()" [canCreate]="canCreate()" (create)="creating.set(true)" (dismissed)="dismissSteps()" />
        } @else if (canManage() && !auth.isGitHubConnected()) {
          <div class="pill pill-amber notice github-banner">
            Connect GitHub to deploy straight from your repositories.
            <a routerLink="/account" fragment="github-connect" class="link-inline">Connect GitHub</a>
          </div>
        }
        <app-usage-totals />

        <div class="list-bar">
          <span class="list-count">{{ shown().length }} project{{ shown().length === 1 ? '' : 's' }}</span>
          <label class="toggle-field"><input type="checkbox" [(ngModel)]="showArchived" /> Show archived</label>
          <app-select label="Sort by" [compact]="true" [options]="sortOptions" [(value)]="sortBy" />
        </div>

        <div class="units">
          @if (store.loading()) {
            @for (card of [1, 2, 3]; track card) {
              <article class="unit" aria-hidden="true">
                <div class="unit-label"><div class="skeleton skeleton-title"></div><div class="skeleton skeleton-line w-70"></div></div>
                <div class="unit-label"><div class="skeleton skeleton-line"></div><div class="skeleton skeleton-line"></div></div>
              </article>
            }
          } @else {
            @for (project of shown(); track project.id) {
              <app-project-card
                [project]="project"
                [canManage]="canManage()"
                (edit)="editing.set(project)"
                (archive)="store.setArchived(project, $event)"
                (remove)="deleting.set(project)"
              />
            }
          }
        </div>
        @if (!store.loading() && !shown().length) {
          <div class="empty panel">
            @if (query().trim(); as text) {
              <p>No projects match “{{ text }}”</p>
              <p class="empty-sub">Try another search term.</p>
            } @else {
              <p>No projects yet</p>
              <p class="empty-sub">A project groups an app with its databases. Start with a GitHub repository or a Docker image.</p>
              <button type="button" class="btn btn-primary u-mt-16" (click)="creating.set(true)" [disabled]="!canCreate()">New project</button>
            }
          </div>
        }
      </div>
    </div>

    @if (creating()) {
      <app-create-dialog (created)="open($event)" (closed)="creating.set(false)" />
    }
    @if (editing(); as project) {
      <app-project-settings-dialog
        [project]="project"
        (saved)="store.replace($event); editing.set(null)"
        (deleteRequested)="editing.set(null); deleting.set(project)"
        (cancelled)="editing.set(null)"
      />
    }
    @if (deleting(); as project) {
      <app-delete-project-dialog
        [project]="project"
        (deleted)="store.remove(project.id); deleting.set(null); plan.refresh()"
        (cancelled)="deleting.set(null)"
      />
    }
  `
})
export class ProjectsPageComponent implements OnInit {
  /** "1" in the address opens the create dialog right away. */
  readonly create = input<string>();

  protected readonly auth = inject(AuthService);
  protected readonly plan = inject(PlanService);
  protected readonly store = inject(ProjectsStore);
  private readonly router = inject(Router);
  private readonly search = viewChild.required<ElementRef<HTMLInputElement>>('search');

  protected readonly sortOptions = SORT_OPTIONS;
  protected readonly query = signal('');
  protected readonly sortBy = signal<SortBy>('name');
  protected readonly showArchived = signal(false);
  protected readonly creating = signal(false);
  protected readonly editing = signal<Project | null>(null);
  protected readonly deleting = signal<Project | null>(null);

  protected readonly suspended = computed(() => this.auth.user()?.accountStatus === 'SUSPENDED');
  protected readonly canManage = computed(() => this.auth.hasDeployAccess());
  protected readonly canCreate = computed(() => this.canManage() && !this.plan.isOverLimits());

  protected readonly steps = computed(() => firstSteps(this.store.projects(), this.auth.isGitHubConnected()));
  private readonly stepsDone = computed(() => this.steps().every(step => step.done));
  protected readonly showSteps = computed(() =>
    !this.store.loading() && !this.suspended() && !this.auth.user()?.onboardingDismissed && !this.stepsDone());

  protected readonly shown = computed(() => {
    const text = this.query().trim().toLowerCase();
    const by = this.sortBy();
    return this.store.projects()
      .filter(project => this.showArchived() || project.status !== 'ARCHIVED')
      .filter(project => [project.name, project.description, ...project.services.map(service => service.name)].join('\n').toLowerCase().includes(text))
      .sort((a, b) => a[by].localeCompare(b[by]) || a.name.localeCompare(b.name));
  });

  constructor() {
    // Once every step is done the guide stays away, also after a project is deleted later.
    effect(() => {
      if (!this.store.loading() && this.stepsDone() && !this.auth.user()?.onboardingDismissed) this.dismissSteps();
    });
  }

  ngOnInit(): void {
    this.store.load();
    this.plan.refresh();
    if (this.create() === '1') {
      this.creating.set(this.canCreate());
      void this.router.navigate(['/dashboard'], { replaceUrl: true });
    }
  }

  protected open(project: Project): void {
    void this.router.navigate(['/projects', project.id]);
  }

  protected dismissSteps(): void {
    this.auth.dismissOnboarding().subscribe();
  }

  protected focusSearch(event: Event): void {
    event.preventDefault();
    this.search().nativeElement.focus();
  }
}
