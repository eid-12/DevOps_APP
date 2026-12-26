import { ResourceQuota } from '@core/models';
import { NEW_SERVICE_QUOTA as COMPUTE } from '@core/plan.service';

/** What a new service may use until its owner changes it under Settings. */
export const NEW_SERVICE_QUOTA: ResourceQuota = { ...COMPUTE, storageGb: 2 };
