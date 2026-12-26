import { DatabaseType, Service } from '@core/models';
import { containerPort } from '@shared/service-info';

export interface TerminalShortcut {
  label: string;
  command: string;
}

const HELP: TerminalShortcut = { label: 'help', command: 'help' };

// The credentials are read from the container's own environment, so they never pass through the browser.
const MYSQL = 'mysql -u"$MYSQL_USER" -p"$MYSQL_PASSWORD"';
const PSQL = 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"';
const REDIS = 'redis-cli -a "$REDIS_PASSWORD" --no-auth-warning';
const MONGO = 'mongosh -u "$MONGO_INITDB_ROOT_USERNAME" -p "$MONGO_INITDB_ROOT_PASSWORD" --quiet --eval';

const DATABASE_SHORTCUTS: Record<DatabaseType, TerminalShortcut[]> = {
  MYSQL: [
    HELP,
    { label: 'databases', command: `${MYSQL} -e 'SHOW DATABASES;'` },
    { label: 'tables', command: `${MYSQL} "$MYSQL_DATABASE" -e 'SHOW TABLES;'` },
    { label: 'version', command: `${MYSQL} -e 'SELECT VERSION();'` }
  ],
  POSTGRESQL: [
    HELP,
    { label: 'databases', command: `${PSQL} -c '\\l'` },
    { label: 'tables', command: `${PSQL} -c '\\dt'` },
    { label: 'roles', command: `${PSQL} -c '\\du'` },
    { label: 'version', command: `${PSQL} -c 'SELECT version();'` }
  ],
  REDIS: [
    HELP,
    { label: 'ping', command: `${REDIS} PING` },
    { label: 'info', command: `${REDIS} INFO server` },
    { label: 'key count', command: `${REDIS} DBSIZE` },
    { label: 'clients', command: `${REDIS} CLIENT LIST` }
  ],
  MONGODB: [
    HELP,
    { label: 'ping', command: `${MONGO} 'db.runCommand({ ping: 1 })'` },
    { label: 'databases', command: `${MONGO} 'db.adminCommand({ listDatabases: 1 })'` },
    { label: 'version', command: `${MONGO} 'db.version()'` }
  ]
};

/** Useful commands to start from, for the engine or app the service runs. */
export function terminalShortcuts(service: Service): TerminalShortcut[] {
  if (service.sourceType === 'DATABASE') return DATABASE_SHORTCUTS[service.sourceDetails.dbType];
  return [
    HELP,
    { label: 'ls', command: 'ls' },
    { label: 'env', command: 'env' },
    { label: 'top', command: 'top -b -n 1 | head -20' },
    { label: 'ps', command: 'ps aux' },
    {
      label: 'curl localhost',
      command: `curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:${containerPort(service)}/ || true`
    }
  ];
}
