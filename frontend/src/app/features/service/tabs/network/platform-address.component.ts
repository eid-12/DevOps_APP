import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, linkedSignal, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Service, VanityStatus } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { CopyButtonComponent } from '@shared/ui/copy-button.component';
import { HostnameCheck } from '../../data/hostname-check';
import { ServiceStore } from '../../data/service.store';
import { AvailabilityMessageComponent } from './availability-message.component';

/** The address CloudBase gives a service, and the one name of their own an account can use instead. */
@Component({
  selector: 'app-platform-address',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AvailabilityMessageComponent, CopyButtonComponent, FormsModule],
  template: `
    <div class="field field-gap-lg">
      <span class="field-label">Address</span>
      @if (service().subdomain; as host) {
        <p class="svc-live-url u-mt-8">
          <a [href]="'https://' + host" target="_blank" rel="noopener">https://{{ host }}</a>
          <app-copy-button class="u-ml-6" [text]="'https://' + host" label="Copy address" />
        </p>
        <p class="muted check-msg">
          {{ held() ? 'This service uses the custom name of your account.'
                    : 'Chosen by CloudBase. You can pick one name of your own per account below.' }}
        </p>
      } @else {
        <p class="muted">Assigned on the first deploy.</p>
      }
    </div>

    <form class="field field-gap-xl" (ngSubmit)="claim()">
      <label for="vanity-name">Your own name (one per account)</label>
      <div class="form-row">
        <input
          id="vanity-name"
          name="name"
          class="form-row-grow"
          placeholder="myapp"
          autocomplete="off"
          spellcheck="false"
          [(ngModel)]="name"
          (ngModelChange)="check.type($event)"
          [disabled]="!store.canManage()"
        />
        <span class="muted">.{{ status()?.baseDomain || 'cloudbase.website' }}</span>
        <button type="button" class="btn btn-ghost" (click)="check.ask(name())" [disabled]="check.checking() || !store.canManage() || !slug()">
          {{ check.checking() ? 'Checking…' : 'Check' }}
        </button>
      </div>
      @if (check.result(); as result) {
        <app-availability-message [result]="result" />
      } @else if (status()?.claimedFqdn && !held()) {
        <p class="muted check-msg is-bad">
          Your account already uses <code>{{ status()?.claimedFqdn }}</code> on another service.
          Release it there, or enter the same name here to move it.
        </p>
      }
      <p class="muted check-msg">3 to 30 lowercase letters, digits or hyphens. Starts with a letter, does not end with a hyphen.</p>
      <div class="modal-actions u-mt-12">
        <button type="submit" class="btn btn-primary" [disabled]="store.saving() || !store.canManage() || !claimable()">
          {{ store.saving() ? 'Saving…' : held() ? 'Change name' : 'Use this name' }}
        </button>
        @if (held()) {
          <button type="button" class="btn btn-ghost" (click)="release()" [disabled]="store.saving() || !store.canManage()">
            Stop using this name
          </button>
        }
      </div>
    </form>
  `
})
export class PlatformAddressComponent implements OnInit {
  readonly service = input.required<Service>();

  protected readonly store = inject(ServiceStore);
  private readonly api = inject(ProjectsApi);

  protected readonly status = signal<VanityStatus | null>(null);
  protected readonly held = computed(() => !!this.status()?.thisServiceHoldsVanity);
  private readonly heldName = computed(() => (this.held() && this.status()?.claimedSlug) || '');
  protected readonly name = linkedSignal(() => this.heldName());
  protected readonly slug = computed(() => this.name().trim().toLowerCase());
  protected readonly check = new HostnameCheck(name => this.api.checkVanityName(this.service().id, name));
  protected readonly claimable = computed(() => {
    const result = this.check.result();
    return !!this.slug() && this.slug() !== this.heldName()
      && !!result?.available && result.domain.split('.')[0].toLowerCase() === this.slug();
  });

  ngOnInit(): void {
    this.loadStatus();
  }

  protected claim(): void {
    if (!this.claimable()) return;
    this.store.save(this.api.claimVanityName(this.service().id, this.slug()), 'The service now uses your name.', 'The name could not be claimed.')
      .subscribe(() => this.loadStatus());
  }

  protected release(): void {
    if (!confirm('Stop using this name? The service gets a new address chosen by CloudBase.')) return;
    this.store.save(this.api.releaseVanityName(this.service().id), 'Name released. The service has a new address.', 'The name could not be released.')
      .subscribe(() => this.loadStatus());
  }

  private loadStatus(): void {
    this.check.result.set(null);
    this.api.getVanityStatus(this.service().id).subscribe({
      next: status => this.status.set(status),
      error: () => this.status.set(null)
    });
  }
}
