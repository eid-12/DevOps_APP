import { DatabaseType, ServiceRuntime } from '@core/models';
import { DATABASE_PRESETS } from './database-presets';
import { RUNTIMES } from './runtimes';
import { SelectOption } from './ui/select.component';

export const RUNTIME_OPTIONS = (Object.keys(RUNTIMES) as ServiceRuntime[]).map(
  (value): SelectOption<ServiceRuntime> => ({
    value,
    label: RUNTIMES[value].label,
    hint: RUNTIMES[value].hint,
    mark: RUNTIMES[value].short
  })
);

export const DATABASE_OPTIONS = (Object.keys(DATABASE_PRESETS) as DatabaseType[]).map(
  (value): SelectOption<DatabaseType> => ({
    value,
    label: DATABASE_PRESETS[value].label,
    hint: DATABASE_PRESETS[value].hint,
    icon: value === 'REDIS' ? 'pi pi-bolt' : 'pi pi-database',
    tag: `:${DATABASE_PRESETS[value].port}`
  })
);
