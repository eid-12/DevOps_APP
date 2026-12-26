import { DatabaseConnection } from '@core/models';

export interface ConnectionDetail {
  label: string;
  value: string;
  /** The value as shown while the password is hidden. */
  masked: string;
  copyable: boolean;
}

const MASK = '••••••••';

/** What an app needs to connect to a database, in the order people look for it. */
export function connectionDetails(connection: DatabaseConnection): ConnectionDetail[] {
  const { password } = connection;
  const rows: Array<[label: string, value: string | undefined, copyable: boolean]> = [
    ['Connection URL', connection.url, true],
    ['JDBC URL (Java)', connection.jdbcUrl, true],
    ['Host (inside the project)', connection.host, false],
    ['Port', connection.port, false],
    ['Database', connection.database, false],
    ['Username', connection.username, false],
    ['Password', password, true]
  ];
  return rows.flatMap(([label, value, copyable]) =>
    value ? [{ label, value, masked: mask(value, password), copyable }] : []);
}

/** Hides the password, also inside URLs, where it is written encoded. */
function mask(value: string, password: string): string {
  if (!password) return value;
  return value.replaceAll(encodeURIComponent(password), MASK).replaceAll(password, MASK);
}
