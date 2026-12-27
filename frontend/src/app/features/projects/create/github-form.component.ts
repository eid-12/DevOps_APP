import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, output, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { AuthService } from '@core/auth.service';
import { friendlyApiMessage } from '@core/friendly-error';
import { GitHubOAuthService } from '@core/github-oauth.service';
import { CreateServiceRequest, EnvironmentVariable, GitHubRepo } from '@core/models';
import { slugify } from '@shared/slug';
import { SelectComponent, SelectOption } from '@shared/ui/select.component';
import { FormActionsComponent } from './form-actions.component';
import { NEW_SERVICE_QUOTA } from './new-service-quota';
import { NewVariablesComponent, namedVariables } from './new-variables.component';
import { freeName, promptKind, suggestedName } from './source-prompt';

/** A new service built from a GitHub repository. */
@Component({
  selector: 'app-github-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormActionsComponent, NewVariablesComponent, ReactiveFormsModule, SelectComponent],
  template: `
    <form class="add-service-form" [formGroup]="form" (ngSubmit)="submit()">
      <div class="field">
        <label for="new-name">Service name</label>
        <input id="new-name" formControlName="name" placeholder="my-service" autocomplete="off" cdkFocusInitial />
      </div>
      <div class="field">
        <span class="field-label">Repository</span>
        <app-select
          label="Repository"
          [search]="true"
          [options]="options()"
          [value]="picked()"
          (valueChange)="pick($event)"
          [disabled]="!options().length"
          [placeholder]="loading() ? 'Loading repositories…' : options().length ? 'Select a repository…' : 'No repositories found'"
        />
        @if (error()) {
          <p class="muted u-text-danger u-text-12 empty-hint">{{ error() }}</p>
        } @else if (!loading() && !options().length) {
          <p class="muted u-text-12 empty-hint">
            Enter the address below, or connect GitHub again from Account. An organization has to approve CloudBase first.
          </p>
        }
      </div>
      <div class="field">
        <label for="new-repo">Repository URL</label>
        <input id="new-repo" formControlName="repositoryUrl" [placeholder]="urlHint()" autocomplete="off" spellcheck="false" />
      </div>
      <div class="field">
        <label for="new-branch">Branch</label>
        <input id="new-branch" formControlName="branch" placeholder="main" autocomplete="off" />
      </div>
      <app-new-variables [(rows)]="variables" />
      <p class="create-form-hint">Root directory, build command and health check are in the service’s settings.</p>
      <app-form-actions label="Deploy" [busy]="busy()" [invalid]="form.invalid" (cancelled)="cancelled.emit()" />
    </form>
  `
})
export class GitHubFormComponent implements OnInit {
  readonly prompt = input('');
  /** Names of the project's other services: a suggested name is none of them. */
  readonly taken = input<string[]>([]);
  readonly busy = input.required<boolean>();
  readonly submitted = output<CreateServiceRequest>();
  readonly cancelled = output<void>();

  private readonly auth = inject(AuthService);
  private readonly github = inject(GitHubOAuthService);

  protected readonly form = inject(NonNullableFormBuilder).group({
    name: ['', [Validators.required, Validators.pattern(/\S/)]],
    repositoryUrl: ['', [Validators.required, Validators.pattern(/github\.com\/[^/\s]+\/[^/\s]+/)]],
    branch: 'main'
  });
  private readonly repositories = signal<GitHubRepo[]>([]);
  protected readonly options = computed(() => this.repositories().map((repo): SelectOption => ({
    value: repo.fullName,
    label: repo.fullName,
    hint: repo.defaultBranch,
    icon: 'pi pi-github',
    tag: repo.isPrivate ? 'Private' : 'Public'
  })));
  protected readonly picked = signal('');
  protected readonly variables = signal<EnvironmentVariable[]>([]);
  protected readonly loading = signal(true);
  protected readonly error = signal('');
  protected readonly urlHint = computed(() => `https://github.com/${this.auth.githubUsername() || 'user'}/my-repo`);

  ngOnInit(): void {
    const prompt = this.prompt().trim();
    this.form.patchValue({
      name: freeName(suggestedName(prompt), this.taken()),
      ...(promptKind(prompt) === 'github' ? { repositoryUrl: prompt } : {})
    });
    this.github.listRepositories().subscribe({
      next: repositories => {
        this.repositories.set(repositories);
        this.loading.set(false);
      },
      error: error => {
        this.loading.set(false);
        this.error.set(friendlyApiMessage(error, 'Your repositories could not be loaded.'));
      }
    });
  }

  protected pick(fullName: string): void {
    const repository = this.repositories().find(repo => repo.fullName === fullName);
    if (!repository) return;
    this.picked.set(fullName);
    this.form.patchValue({
      repositoryUrl: repository.htmlUrl,
      branch: repository.defaultBranch || 'main',
      ...(this.form.controls.name.value.trim() ? {} : { name: freeName(slugify(repository.name), this.taken()) })
    });
  }

  protected submit(): void {
    if (this.form.invalid || this.busy()) return;
    const { name, repositoryUrl, branch } = this.form.getRawValue();
    this.submitted.emit({
      name: name.trim(),
      sourceType: 'GITHUB',
      sourceDetails: {
        repositoryUrl: repositoryUrl.trim(),
        branch: branch.trim() || 'main',
        autoDeploy: true,
        runtime: 'node'
      },
      envVars: namedVariables(this.variables()),
      quota: NEW_SERVICE_QUOTA
    });
  }
}
