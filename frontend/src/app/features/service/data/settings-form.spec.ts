import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { Service } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { aService } from '../../../../testing/fixtures';
import { ServiceStore } from './service.store';
import { SettingsForm } from './settings-form';

describe('SettingsForm', () => {
  const service = signal<Service | null>(null);
  const updateService = vi.fn();

  function open(opened: Service): SettingsForm {
    service.set(opened);
    updateService.mockReset().mockReturnValue(of(opened));
    TestBed.configureTestingModule({
      providers: [
        SettingsForm,
        { provide: ProjectsApi, useValue: { updateService } },
        { provide: ServiceStore, useValue: { service, save: (change: unknown) => change } }
      ]
    });
    const form = TestBed.inject(SettingsForm);
    TestBed.tick();
    return form;
  }

  it('saves a service that reserves no storage', () => {
    const form = open(aService({ quota: { memoryMb: 128, cpuMilli: 100, storageGb: 0 } }));
    form.saveScale();
    expect(updateService).toHaveBeenCalledWith(expect.any(String),
      expect.objectContaining({ quota: { memoryMb: 128, cpuMilli: 100, storageGb: 0 } }));
  });

  it('does not send a value that is out of range', () => {
    const form = open(aService());
    form.scale.patchValue({ memoryMb: 1 });
    form.saveScale();
    expect(updateService).not.toHaveBeenCalled();
  });

  it('keeps what is being typed when newer data arrives', () => {
    const form = open(aService({ name: 'before' }));
    form.source.controls.name.setValue('typed');
    form.source.markAsDirty();
    service.set(aService({ name: 'from the server' }));
    TestBed.tick();
    expect(form.source.controls.name.value).toBe('typed');
  });
});
