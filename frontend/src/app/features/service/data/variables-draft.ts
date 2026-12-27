import { Injectable, computed, effect, inject, signal, untracked } from '@angular/core';
import { EnvironmentVariable } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { mergeVariables } from '@shared/env-file';
import { ServiceStore } from './service.store';

/**
 * The service's own variables while they are being edited. Kept by the page rather than by the tab, so unsaved
 * edits survive a look at another tab; fresh data from the API only replaces them when nothing is unsaved.
 */
@Injectable()
export class VariablesDraft {
  private readonly api = inject(ProjectsApi);
  private readonly store = inject(ServiceStore);

  readonly rows = signal<EnvironmentVariable[]>([]);
  readonly dirty = signal(false);

  readonly state = computed(() => {
    if (this.dirty()) return { label: 'Unsaved changes', tone: 'sync-unsaved' };
    if (this.store.service()?.envPendingDeploy) return { label: 'Saved, waiting for a deploy', tone: 'sync-pending' };
    return { label: 'In use', tone: 'sync-live' };
  });

  constructor() {
    effect(() => {
      const service = this.store.service();
      if (service && !untracked(this.dirty)) this.rows.set(service.envVars.filter(variable => !variable.fromShared));
    });
  }

  add(): number {
    this.change(rows => [...rows, { key: '', value: '', isSecret: false }]);
    return this.rows().length - 1;
  }

  addAll(variables: EnvironmentVariable[]): void {
    this.change(rows => mergeVariables(rows, variables));
  }

  edit(index: number, patch: Partial<EnvironmentVariable>): void {
    this.change(rows => rows.map((row, i) => (i === index ? { ...row, ...patch } : row)));
  }

  remove(index: number): void {
    this.change(rows => rows.filter((_, i) => i !== index));
  }

  save(): void {
    const service = this.store.service();
    if (!service) return;
    this.store.save(this.api.updateVariables(service.id, this.rows()), 'Variables saved', 'Save failed')
      .subscribe(() => this.dirty.set(false));
  }

  private change(edit: (rows: EnvironmentVariable[]) => EnvironmentVariable[]): void {
    this.rows.update(edit);
    this.dirty.set(true);
  }
}
