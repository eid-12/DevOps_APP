import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { catchError, of } from 'rxjs';
import { ProjectsApi } from '@core/projects-api.service';
import { CopyButtonComponent } from '@shared/ui/copy-button.component';
import { connectionDetails } from '../../data/connection-details';

/** How an app of the same project connects to this database. The password stays hidden until asked for. */
@Component({
  selector: 'app-database-connection',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [CopyButtonComponent],
  template: `
    @if (connection.value(); as connection) {
      <div class="conn-head u-mt-18">
        <h4>Connect your app</h4>
        <button type="button" class="btn btn-ghost btn-sm" [attr.aria-pressed]="revealed()" (click)="revealed.set(!revealed())">
          {{ revealed() ? 'Hide password' : 'Show password' }}
        </button>
      </div>
      @if (connection.appVariable; as variable) {
        <p class="conn-help">
          Add this line to your app service's variables. CloudBase fills in the password when it deploys, so you never
          copy the secret by hand.
        </p>
        <div class="conn-box">
          <code class="mono">{{ variable }}</code>
          <app-copy-button [text]="variable" label="Copy variable" [primary]="true" />
        </div>
      }
      <dl class="svc-dl u-mt-10">
        @for (detail of details(); track detail.label) {
          <div>
            <dt>{{ detail.label }}</dt>
            <dd class="mono conn-value">
              <span>{{ revealed() ? detail.value : detail.masked }}</span>
              @if (detail.copyable) {
                <app-copy-button [text]="detail.value" [label]="'Copy ' + detail.label" />
              }
            </dd>
          </div>
        }
      </dl>
    }
  `
})
export class DatabaseConnectionComponent {
  readonly serviceId = input.required<string>();

  private readonly api = inject(ProjectsApi);
  protected readonly connection = rxResource({
    params: () => this.serviceId(),
    stream: ({ params: id }) => this.api.getDatabaseConnection(id).pipe(catchError(() => of(null)))
  });
  protected readonly details = computed(() => {
    const connection = this.connection.value();
    return connection ? connectionDetails(connection) : [];
  });
  protected readonly revealed = signal(false);
}
