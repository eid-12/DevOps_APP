import { UserAccount } from '@core/models';
import { SelectOption } from '@shared/ui/select.component';

export interface UserFilter {
  search: string;
  role: 'ALL' | 'ADMIN' | 'USER';
  status: 'ALL' | 'PENDING_ACTIVATION' | 'ACTIVE' | 'SUSPENDED';
  deploy: 'ALL' | 'ENABLED' | 'DISABLED';
  email: 'ALL' | 'VERIFIED' | 'UNVERIFIED';
}

export const EVERYONE: UserFilter = { search: '', role: 'ALL', status: 'ALL', deploy: 'ALL', email: 'ALL' };

export function filterUsers(users: UserAccount[], filter: UserFilter): UserAccount[] {
  const search = filter.search.trim().toLowerCase();
  return users.filter(user =>
    `${user.name}\n${user.email}`.toLowerCase().includes(search)
    && (filter.role === 'ALL' || user.role === filter.role)
    && (filter.status === 'ALL' || user.accountStatus === filter.status)
    && (filter.deploy === 'ALL' || user.deploymentEnabled === (filter.deploy === 'ENABLED'))
    && (filter.email === 'ALL' || !!user.emailVerified === (filter.email === 'VERIFIED')));
}

export const ROLE_OPTIONS: SelectOption<UserFilter['role']>[] = [
  { label: 'All roles', value: 'ALL', icon: 'pi pi-users' },
  { label: 'Admin', value: 'ADMIN', icon: 'pi pi-shield' },
  { label: 'User', value: 'USER', icon: 'pi pi-user' }
];

export const STATUS_OPTIONS: SelectOption<UserFilter['status']>[] = [
  { label: 'All statuses', value: 'ALL', icon: 'pi pi-filter' },
  { label: 'Pending Activation', value: 'PENDING_ACTIVATION', icon: 'pi pi-clock' },
  { label: 'Active', value: 'ACTIVE', icon: 'pi pi-check-circle' },
  { label: 'Suspended', value: 'SUSPENDED', icon: 'pi pi-ban' }
];

export const DEPLOY_OPTIONS: SelectOption<UserFilter['deploy']>[] = [
  { label: 'All access', value: 'ALL', icon: 'pi pi-filter' },
  { label: 'Enabled', value: 'ENABLED', icon: 'pi pi-play' },
  { label: 'Disabled', value: 'DISABLED', icon: 'pi pi-pause' }
];

export const EMAIL_OPTIONS: SelectOption<UserFilter['email']>[] = [
  { label: 'All emails', value: 'ALL', icon: 'pi pi-envelope' },
  { label: 'Verified', value: 'VERIFIED', icon: 'pi pi-check-circle' },
  { label: 'Unverified', value: 'UNVERIFIED', icon: 'pi pi-exclamation-circle' }
];
