import { ChangeDetectionStrategy, Component, OnInit, computed, effect, inject, input, signal } from '@angular/core';
import { Title } from '@angular/platform-browser';
import { Router, RouterLink } from '@angular/router';
import { Project, Service } from '@core/models';
import { PlanService } from '@core/plan.service';
import { DeleteServiceDialogComponent } from '@shared/delete-service-dialog.component';
import { NoticeComponent } from '@shared/ui/notice.component';
import { CreateDialogComponent } from '../create/create-dialog.component';
import { DeleteProjectDialogComponent } from '../dialogs/delete-project-dialog.component';
import { ProjectSettingsDialogComponent } from '../dialogs/project-settings-dialog.component';
import { ProjectStore } from './project.store';
import { ServiceRowComponent } from './service-row.component';
import { SharedVariablesComponent } from './shared-variables.component';

type Dialog = 'add' | 'settings' | 'delete';

/** One project: its services and the variables they share. */
@Component({
  selector: 'app-project-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [ProjectStore],
  imports: [
    CreateDialogComponent,
    DeleteProjectDialogComponent,
    DeleteServiceDialogComponent,
    NoticeComponent,
    ProjectSettingsDialogComponent,
    RouterLink,
    ServiceRowComponent,
    SharedVariablesComponent
  ],
  template: `
    <div class="page">
      <div class="container">
        <header class="page-top">
          <div>
            <a class="btn btn-ghost btn-sm back-btn" routerLink="/dashboard">← Projects</a>
            <h1 class="page-title">{{ store.project()?.name ?? (store.loading() ? '…' : 'Project') }}</h1>
            @if (store.project()?.description; as description) { <p class="page-sub">{{ description }}</p> }
          </div>
          @if (store.project()) {
            <div class="page-actions">
              <button type="button" class="btn btn-ghost" (click)="dialog.set('settings')">Settings</button>
              <button type="button" class="btn btn-primary" (click)="dialog.set('add')" [disabled]="!canAdd()" [title]="store.addBlockedReason()">
                Add service
              </button>
            </div>
          }
        </header>

        @if (store.project(); as project) {
          <app-notice [(notice)]="store.notice" />
          @if (store.archived()) {
            <div class="pill pill-amber notice">This project is archived: it is hidden from your project list and gets no new services. Its services keep running. Restore it from Settings.</div>
          }
          @if (!store.canManage()) {
            <div class="pill pill-red notice">Your account cannot deploy yet. Changes are locked until an admin enables deploys.</div>
          }

          <nav class="svc-tabs project-tabs" aria-label="Project">
            <a class="svc-tab" routerLink="." [class.active]="!showVariables()" [attr.aria-current]="showVariables() ? null : 'page'">Services</a>
            <a class="svc-tab" routerLink="." [queryParams]="{ tab: 'variables' }" [class.active]="showVariables()" [attr.aria-current]="showVariables() ? 'page' : null">
              Project Variables
            </a>
          </nav>

          @if (showVariables()) {
            <app-shared-variables />
          } @else if (project.services.length) {
            <div class="services">
              @for (service of project.services; track service.id) {
                <app-service-row [service]="service" (remove)="deleting.set(service)" />
              }
            </div>
          } @else {
            <div class="empty panel">
              <p>No services yet</p>
              <p class="empty-sub">Add a GitHub repo, Docker image, or database to get started.</p>
              @if (store.canManage()) {
                <button type="button" class="btn btn-primary u-mt-16" (click)="dialog.set('add')" [disabled]="!canAdd()" [title]="store.addBlockedReason()">
                  Add service
                </button>
                @if (store.addBlockedReason(); as reason) { <p class="empty-sub u-mt-4">{{ reason }}</p> }
              }
            </div>
          }
        } @else if (store.loading()) {
          <div class="services" aria-hidden="true">
            @for (row of [1, 2, 3]; track row) {
              <div class="service skeleton-card">
                <div class="skeleton skeleton-title"></div>
                <div class="skeleton skeleton-line w-55"></div>
              </div>
            }
          </div>
        } @else {
          <div class="empty panel" role="alert">
            <p>Project unavailable</p>
            <p class="empty-sub">{{ store.notice()?.text }}</p>
            <a class="btn btn-primary u-mt-16" routerLink="/dashboard">Back to projects</a>
          </div>
        }
      </div>
    </div>

    @if (store.project(); as project) {
      @switch (dialog()) {
        @case ('add') {
          <app-create-dialog [project]="project" (created)="added($event)" (closed)="dialog.set(null)" />
        }
        @case ('settings') {
          <app-project-settings-dialog
            [project]="project"
            (saved)="saved($event)"
            (deleteRequested)="dialog.set('delete')"
            (cancelled)="dialog.set(null)"
          />
        }
        @case ('delete') {
          <app-delete-project-dialog [project]="project" (deleted)="leave()" (cancelled)="dialog.set(null)" />
        }
      }
    }
    @if (deleting(); as service) {
      <app-delete-service-dialog [service]="service" (deleted)="deleted(service)" (cancelled)="deleting.set(null)" />
    }
  `
})
export class ProjectPageComponent implements OnInit {
  /** From the address. */
  readonly projectId = input.required<string>();
  readonly tab = input<string>();

  protected readonly store = inject(ProjectStore);
  private readonly plan = inject(PlanService);
  private readonly router = inject(Router);
  private readonly title = inject(Title);

  protected readonly showVariables = computed(() => this.tab() === 'variables');
  protected readonly canAdd = computed(() => this.store.canManage() && !this.store.addBlockedReason());
  protected readonly dialog = signal<Dialog | null>(null);
  protected readonly deleting = signal<Service | null>(null);

  constructor() {
    effect(() => {
      const project = this.store.project();
      if (project) this.title.setTitle(`${project.name} · CloudBase`);
    });
  }

  ngOnInit(): void {
    this.store.open(this.projectId());
  }

  protected added(project: Project): void {
    this.dialog.set(null);
    this.store.project.set(project);
    this.plan.refresh();
  }

  protected saved(project: Project): void {
    this.dialog.set(null);
    this.store.project.set(project);
    this.store.succeed('Project saved');
  }

  protected deleted(service: Service): void {
    this.deleting.set(null);
    this.store.remove(service.id);
    this.store.succeed(`${service.name} deleted`);
  }

  protected leave(): void {
    void this.router.navigate(['/dashboard']);
  }
}
