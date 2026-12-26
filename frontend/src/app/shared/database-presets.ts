import { DatabaseType } from '@core/models';

export interface DatabasePreset {
  label: string;
  /** Suggested service name. */
  name: string;
  port: number;
  /** Where the engine keeps its data. */
  mountPath: string;
  hint: string;
}

export const DATABASE_PRESETS: Record<DatabaseType, DatabasePreset> = {
  POSTGRESQL: {
    label: 'PostgreSQL',
    name: 'postgres',
    port: 5432,
    mountPath: '/var/lib/postgresql/data',
    hint: 'Private to the project. Your apps reach it by its service name on port 5432.'
  },
  MYSQL: {
    label: 'MySQL',
    name: 'mysql',
    port: 3306,
    mountPath: '/var/lib/mysql',
    hint: 'Private to the project. Your apps reach it by its service name on port 3306.'
  },
  REDIS: {
    label: 'Redis',
    name: 'redis',
    port: 6379,
    mountPath: '/data',
    hint: 'In-memory cache and queue. The password is generated on deploy.'
  },
  MONGODB: {
    label: 'MongoDB',
    name: 'mongodb',
    port: 27017,
    mountPath: '/data/db',
    hint: 'Document store. The credentials are generated on deploy.'
  }
};
