import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { containerHost, containerPort } from '@shared/service-info';
import { ServiceStore } from '../../data/service.store';
import { CustomDomainComponent } from './custom-domain.component';
import { PlatformAddressComponent } from './platform-address.component';

@Component({
  selector: 'app-network-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [CustomDomainComponent, PlatformAddressComponent],
  template: `
    @if (store.service(); as service) {
      <section class="panel svc-panel">
        <h3>Networking</h3>
        @if (service.sourceType === 'DATABASE') {
          <p class="muted u-mb-16">
            A database has no public address. Only services in the same project can reach it, using the host and port below.
          </p>
        } @else {
          <p class="muted u-mb-16">
            Your app is served over HTTPS at the address below. You can also give it a name of your own, or connect your domain.
          </p>
          <app-platform-address [service]="service" />
          <app-custom-domain [service]="service" />
        }

        <div class="net-ports">
          <h4>Ports</h4>
          @if (service.sourceType === 'DATABASE') {
            <div class="port-row"><span>TCP</span><code>{{ port(service) }}</code><span class="pill pill-amber">private network</span></div>
          } @else {
            <div class="port-row"><span>HTTP</span><code>{{ port(service) }} → 443</code><span class="pill pill-green">public</span></div>
          }
          <div class="port-row"><span>Container</span><code>{{ host(service) }}</code><span class="pill pill-indigo">internal</span></div>
        </div>
      </section>
    }
  `
})
export class NetworkTabComponent {
  protected readonly store = inject(ServiceStore);
  protected readonly port = containerPort;
  protected readonly host = containerHost;
}
