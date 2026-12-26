import { aUser } from '../../../../testing/fixtures';
import { EVERYONE, filterUsers } from './user-filter';

describe('filterUsers', () => {
  const sara = aUser();
  const omar = aUser({ id: 'u2', name: 'Omar', email: 'omar@example.test', deploymentEnabled: false, emailVerified: false });
  const users = [sara, omar];

  it('shows everyone at first', () => expect(filterUsers(users, EVERYONE)).toEqual(users));

  it('searches names and emails without regard to case', () => {
    expect(filterUsers(users, { ...EVERYONE, search: ' OMAR@ ' })).toEqual([omar]);
    expect(filterUsers(users, { ...EVERYONE, search: 'ali' })).toEqual([sara]);
  });

  it('combines filters', () => {
    expect(filterUsers(users, { ...EVERYONE, deploy: 'DISABLED', email: 'UNVERIFIED' })).toEqual([omar]);
    expect(filterUsers(users, { ...EVERYONE, deploy: 'ENABLED', email: 'UNVERIFIED' })).toEqual([]);
  });
});
