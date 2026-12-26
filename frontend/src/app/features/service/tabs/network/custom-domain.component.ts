import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, input, linkedSignal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Service } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { HostnameCheck } from '../../data/hostname-check';
import { ServiceStore } from '../../data/service.store';
import { AvailabilityMessageComponent } from './availability-message.component';

/** The API drops a requested domain that is not proven within this time. */
const PROOF_TIME_MS = 72 * 60 * 60 * 1000;

/** The owner's own domain for a service. It goes live only after a DNS record proves the domain is theirs. */
@Component({
  selector: 'app-custom-domain',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AvailabilityMessageComponent, DatePipe, FormsModule],
  template: `
    <form (ngSubmit)="save()">
      <div class="field">
        <label for="custom-domain">Custom domain</label>
        <div class="form-row">
          <input
            id="custom-domain"
            name="domain"
            class="form-row-grow-lg"
            placeholder="app.example.com"
            autocomplete="off"
            spellcheck="false"
            [(ngModel)]="domain"
            (ngModelChange)="check.type($event)"
            [disabled]="!store.canManage()"
          />
          <button type="button" class="btn btn-ghost" (click)="check.ask(domain())" [disabled]="check.checking() || !store.canManage() || !wanted()">
            {{ check.checking() ? 'Checking…' : 'Check availability' }}
          </button>
        </div>
        @if (check.result(); as result) {
          <app-availability-message [result]="result" />
        }
        <p class="muted check-msg">
          Point a CNAME (or ALIAS) record of this hostname to <code>cloudbase.website</code>, then save and prove it is
          yours with the TXT record shown.
        </p>
      </div>

      @if (service().customDomainPending; as pending) {
        <div class="domain-verify" role="status">
          <p><strong>Waiting for verification:</strong>&ngsp;<code>{{ pending }}</code> is not live yet.</p>
          <p class="muted">
            Add this TXT record at your DNS provider, then select Verify.
            @if (expires(); as time) { The request expires on {{ time | date: 'medium' }}. }
          </p>
          <div class="port-row"><span>Name</span><code>_cloudbase-challenge.{{ pending }}</code></div>
          <div class="port-row"><span>Value</span><code>cloudbase-verify={{ service().customDomainToken }}</code></div>
          <button type="button" class="btn btn-primary u-mt-16" (click)="verify()" [disabled]="store.saving() || !store.canManage()">
            {{ store.saving() ? 'Checking DNS…' : 'Verify' }}
          </button>
        </div>
      }
      @if (service().customDomain; as live) {
        <p class="svc-live-url">Live at <a [href]="'https://' + live" target="_blank" rel="noopener">https://{{ live }}</a></p>
      }

      <div class="modal-actions u-mt-16">
        <button type="submit" class="btn btn-primary" [disabled]="store.saving() || !store.canManage() || !savable()">
          {{ store.saving() ? 'Saving…' : 'Save custom domain' }}
        </button>
        @if (service().customDomain || service().customDomainPending) {
          <button type="button" class="btn btn-ghost" (click)="remove()" [disabled]="store.saving() || !store.canManage()">Remove</button>
        }
      </div>
    </form>
  `
})
export class CustomDomainComponent {
  readonly service = input.required<Service>();

  protected readonly store = inject(ServiceStore);
  private readonly api = inject(ProjectsApi);

  private readonly current = computed(() => this.service().customDomain ?? '');
  protected readonly domain = linkedSignal(() => this.current());
  protected readonly wanted = computed(() => this.domain().trim().toLowerCase());
  protected readonly check = new HostnameCheck(domain => this.api.checkCustomDomain(this.service().id, domain));
  /** Only a domain that was just found to be available. */
  protected readonly savable = computed(() => {
    const result = this.check.result();
    return !!this.wanted() && this.wanted() !== this.current()
      && !!result?.available && result.domain.toLowerCase() === this.wanted();
  });
  protected readonly expires = computed(() => {
    const requested = this.service().customDomainRequestedAt;
    return requested ? Date.parse(requested) + PROOF_TIME_MS : null;
  });

  protected save(): void {
    if (!this.savable()) return;
    this.store.save(
      this.api.setCustomDomain(this.service().id, this.wanted()),
      saved => saved.customDomainPending
        ? 'Saved. Add the TXT record below, then verify to make the domain live.'
        : 'Custom domain saved',
      'The domain could not be saved.'
    ).subscribe(() => this.check.result.set(null));
  }

  protected verify(): void {
    this.store.save(
      this.api.verifyCustomDomain(this.service().id),
      saved => `Verified. ${saved.customDomain} is now live.`,
      'The domain could not be verified.'
    ).subscribe();
  }

  protected remove(): void {
    this.store.save(this.api.setCustomDomain(this.service().id, ''), 'Custom domain removed', 'The domain could not be removed.')
      .subscribe(() => {
        this.domain.set('');
        this.check.result.set(null);
      });
  }
}
