import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { Service } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { ModalComponent } from '@shared/ui/modal.component';
import { branchOf } from '../../data/previews';
import { ServiceStore } from '../../data/service.store';

/** On the overview of a preview: what it belongs to, and putting it live. */
@Component({
  selector: 'app-preview-banner',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ModalComponent, RouterLink],
  template: `
    <section class="panel svc-panel u-mb-16">
      <div class="svc-panel-head">
        <div>
          <h3>Preview of {{ original()?.name ?? 'another service' }}</h3>
          <p class="muted u-text-12 u-mt-4">
            Runs the branch <span class="mono">{{ branch() }}</span>. Every push to it updates this preview, not your live
            service. Removed 7 days after its last deploy.
          </p>
        </div>
        <div class="dep-item-actions">
          @if (original(); as live) {
            <a class="btn btn-ghost btn-sm" [routerLink]="['/projects', live.projectId, 'services', live.id]">Open live service</a>
          }
          <button type="button" class="btn btn-primary btn-sm" (click)="asking.set(true)" [disabled]="!publishable()">Publish</button>
        </div>
      </div>
    </section>
    @if (asking()) {
      <app-modal heading="Publish this version?" [narrow]="true" [busy]="busy()" (closed)="asking.set(false)">
        <p class="modal-desc">
          <strong>{{ original()?.name }}</strong> will run exactly the version you see here. Your variables and data stay as
          they are. Also merge <span class="mono">{{ branch() }}</span> on GitHub: the next push to the live branch
          replaces this version.
        </p>
        <div class="modal-actions u-mt-16">
          <button type="button" class="btn btn-ghost" (click)="asking.set(false)" [disabled]="busy()">Cancel</button>
          <button type="button" class="btn btn-primary" (click)="publish()" [disabled]="busy()">{{ busy() ? 'Publishing…' : 'Publish' }}</button>
        </div>
      </app-modal>
    }
  `
})
export class PreviewBannerComponent {
  readonly service = input.required<Service>();

  private readonly store = inject(ServiceStore);
  private readonly api = inject(ProjectsApi);
  private readonly router = inject(Router);

  protected readonly asking = signal(false);
  protected readonly busy = signal(false);
  protected readonly branch = computed(() => branchOf(this.service()));
  protected readonly original = computed(() =>
    this.store.project()?.services.find(service => service.id === this.service().previewOf));
  protected readonly publishable = computed(() =>
    this.store.canDeploy() && !!this.original() && this.service().status === 'RUNNING');

  protected publish(): void {
    if (this.busy()) return;
    this.busy.set(true);
    this.api.publishPreview(this.service().id).pipe(finalize(() => {
      this.busy.set(false);
      this.asking.set(false);
    })).subscribe({
      next: deployment => void this.router.navigate(
        ['/projects', deployment.projectId, 'services', deployment.serviceId], { queryParams: { tab: 'deployments' } }),
      error: error => this.store.fail(error, 'The preview could not be published.')
    });
  }
}
