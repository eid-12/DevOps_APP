import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Service } from '@core/models';
import { STATUS_LABELS, publicHost } from '@shared/service-info';
import { ServiceStore } from '../../data/service.store';
import { branchOf, previewsOf } from '../../data/previews';
import { NewPreviewDialogComponent } from './new-preview-dialog.component';

/** The previews of a service, on its overview. */
@Component({
  selector: 'app-previews-panel',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [NewPreviewDialogComponent, RouterLink],
  template: `
    <section class="panel svc-panel u-mt-16">
      <div class="svc-panel-head">
        <div>
          <h3>Previews</h3>
          <p class="muted u-text-12 u-mt-4">Try another branch at its own address before your visitors see it.</p>
        </div>
        <button type="button" class="btn btn-ghost btn-sm" (click)="asking.set(true)" [disabled]="!store.canManage()">New preview</button>
      </div>
      <div class="dep-list">
        @for (preview of previews(); track preview.id) {
          <article class="dep-item">
            <div class="dep-item-main">
              <div class="dep-item-left">
                <span class="mono">{{ branchOf(preview) }}</span>
                <span class="muted">{{ labels[preview.status] }}</span>
                @if (preview.status === 'RUNNING' && hostOf(preview); as host) {
                  <a [href]="'https://' + host" target="_blank" rel="noopener">{{ host }}</a>
                }
              </div>
              <div class="dep-item-actions">
                <a class="btn btn-ghost btn-sm" [routerLink]="['/projects', preview.projectId, 'services', preview.id]">Open</a>
              </div>
            </div>
          </article>
        } @empty {
          <p class="muted u-pad-empty-sm">No previews. Push a branch to GitHub, then make a preview of it here.</p>
        }
      </div>
    </section>
    @if (asking()) {
      <app-new-preview-dialog [service]="service()" (closed)="asking.set(false)" />
    }
  `
})
export class PreviewsPanelComponent {
  readonly service = input.required<Service>();

  protected readonly store = inject(ServiceStore);
  protected readonly asking = signal(false);
  protected readonly labels = STATUS_LABELS;
  protected readonly branchOf = branchOf;
  protected readonly hostOf = publicHost;
  protected readonly previews = computed(() => previewsOf(this.service(), this.store.project()));
}
