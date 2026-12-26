package com.cloudbase.service.backup;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.DatabaseType;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.service.support.EnvVars;

import java.util.Map;

/**
 * How one kind of service is backed up and put back. The scripts read {@code $FILE} (in /backup), {@code $DB} and
 * {@code $PASSWORD} from their environment and contain nothing a user chose.
 *
 * @param extension of the backup file, which says what tool opens it
 * @param offline   the service must not run while its data is put back; such a script sees the data folder as /data
 */
record BackupRecipe(String extension, String image, String saveScript, String restoreScript, boolean offline,
                    Map<String, String> env) {

    // Pinned by digest (alpine 3.20): it mounts tenant data, so its image must never change silently.
    static final String TOOLS_IMAGE = "alpine@sha256:d9e853e87e55526f6b2917df91a2115c36dd7c696a35be12163d44e6e2a4b6bc";

    static final int NO_SPACE = 28;

    /**
     * Stops before the disk every customer shares runs low (5 GB free), limits one backup to 2 GB, and gives the file
     * its final name only when it is complete. The last line printed is its size.
     */
    private static final String SAVE = """
            set -eu
            umask 077
            cd /backup
            trap 'rm -f "$FILE.part"' EXIT
            free=$(df -Pk . | awk 'NR==2 {print $4}')
            [ "$free" -gt 5242880 ] || exit 28
            ulimit -f 4194304
            %s
            [ -s "$FILE.part" ]
            mv "$FILE.part" "$FILE"
            wc -c < "$FILE"
            """;
    private static final String RESTORE = """
            set -eu
            [ -s "/backup/$FILE" ]
            %s
            """;

    /** Loads into a second database and swaps the two, so a damaged backup never costs the current data. */
    private static final String POSTGRES_RESTORE = """
            export PGHOST=127.0.0.1 PGUSER=cbuser
            NEW=cb_restore_new
            OLD=cb_restore_old
            dropdb --if-exists --force "$NEW"
            createdb "$NEW"
            pg_restore --exit-on-error --no-owner -d "$NEW" "/backup/$FILE"
            dropdb --if-exists --force "$OLD"
            psql -q -v ON_ERROR_STOP=1 -v db="$DB" -v new="$NEW" -v old="$OLD" -d template1 <<'SQL'
            ALTER DATABASE :"db" WITH ALLOW_CONNECTIONS false;
            SELECT count(pg_terminate_backend(pid)) FROM pg_stat_activity WHERE datname = :'db';
            BEGIN;
            ALTER DATABASE :"db" RENAME TO :"old";
            ALTER DATABASE :"new" RENAME TO :"db";
            COMMIT;
            SQL
            dropdb --if-exists --force "$OLD"
            """;

    static boolean fits(ServiceEntity service) {
        return service.getSourceType() == ServiceSourceType.DATABASE
                || service.getVolumeMountPath() != null && !service.getVolumeMountPath().isBlank();
    }

    /** Early MySQL services named "mysql" live in the server's own schema, which cannot be replaced while it runs. */
    static boolean canBeRestored(ServiceEntity service) {
        return service.getSourceType() != ServiceSourceType.DATABASE || typeOf(service) != DatabaseType.MYSQL
                || !ComposeGenerator.isSystemDatabase(ComposeGenerator.databaseName(service));
    }

    private static DatabaseType typeOf(ServiceEntity service) {
        return DatabaseType.valueOf(String.valueOf(service.getSourceDetails() == null ? "POSTGRESQL"
                : service.getSourceDetails().getOrDefault("dbType", "POSTGRESQL")));
    }

    static BackupRecipe of(ServiceEntity service) {
        if (service.getSourceType() != ServiceSourceType.DATABASE) {
            return files();
        }
        DatabaseType type = typeOf(service);
        String image = ComposeGenerator.databaseImage(type);
        String db = ComposeGenerator.databaseName(service);
        return switch (type) {
            case POSTGRESQL -> new BackupRecipe("dump", image,
                    save("pg_dump -h 127.0.0.1 -U cbuser -d \"$DB\" -Fc -f \"$FILE.part\""),
                    restore(POSTGRES_RESTORE), false, env(service, db, "DB_PASSWORD", "PGPASSWORD"));
            case MYSQL -> new BackupRecipe("sql.gz", image,
                    save("""
                            set -o pipefail
                            mysqldump -h 127.0.0.1 -uroot --single-transaction --routines --triggers --events \
                            --no-tablespaces --set-gtid-purged=OFF "$DB" | gzip > "$FILE.part"
                            """),
                    restore("""
                            set -o pipefail
                            gzip -t "/backup/$FILE"
                            mysql -h 127.0.0.1 -uroot -e "DROP DATABASE IF EXISTS \\`$DB\\`; CREATE DATABASE \\`$DB\\`"
                            gunzip -c "/backup/$FILE" | mysql -h 127.0.0.1 -uroot "$DB"
                            """), false, env(service, db, "DB_ROOT_PASSWORD", "MYSQL_PWD"));
            case MONGODB -> new BackupRecipe("archive.gz", image,
                    save("mongodump --quiet --host 127.0.0.1 -u cbuser -p \"$PASSWORD\" --authenticationDatabase admin "
                            + "--gzip --archive=\"$FILE.part\""),
                    // Accounts stay as they are; everything else that is not in the backup goes.
                    restore("""
                            gzip -t "/backup/$FILE" 2>/dev/null || [ -s "/backup/$FILE" ]
                            mongosh --quiet --host 127.0.0.1 -u cbuser -p "$PASSWORD" --authenticationDatabase admin --eval '
                              db.adminCommand({ listDatabases: 1 }).databases.map(d => d.name)
                                .filter(name => !["admin", "config", "local"].includes(name))
                                .forEach(name => db.getSiblingDB(name).dropDatabase())'
                            mongorestore --quiet --host 127.0.0.1 -u cbuser -p "$PASSWORD" --authenticationDatabase admin \
                            --drop --stopOnError --nsExclude 'admin.*' --nsExclude 'config.*' --gzip --archive="/backup/$FILE"
                            """), false, env(service, db, "MONGO_PASSWORD", "PASSWORD"));
            case REDIS -> new BackupRecipe("rdb", image,
                    save("""
                            redis-cli -h 127.0.0.1 --no-auth-warning --rdb "$FILE.part" > /dev/null
                            [ "$(head -c 5 "$FILE.part")" = REDIS ]
                            """),
                    // Redis reads its file only when it starts, and writes it when it stops.
                    restore("""
                            [ "$(head -c 5 "/backup/$FILE")" = REDIS ]
                            cp "/backup/$FILE" /data/dump.rdb.new
                            mv /data/dump.rdb.new /data/dump.rdb
                            rm -rf /data/appendonlydir
                            """), true, env(service, db, "REDIS_PASSWORD", "REDISCLI_AUTH"));
        };
    }

    /** The files an app keeps in its volume. */
    private static BackupRecipe files() {
        return new BackupRecipe("tar.gz", TOOLS_IMAGE,
                save("tar -C /data -czf \"$FILE.part\" ."),
                restore("""
                        tar -tzf "/backup/$FILE" > /dev/null
                        find /data -mindepth 1 -delete
                        tar -C /data -xzf "/backup/$FILE"
                        """), true, Map.of());
    }

    boolean ofFiles() {
        return image.equals(TOOLS_IMAGE);
    }

    private static Map<String, String> env(ServiceEntity service, String db, String storedAs, String readAs) {
        String password = service.getEnvVars() == null ? "" : EnvVars.plainValue(service.getEnvVars().get(storedAs));
        return Map.of("DB", db, readAs, password);
    }

    private static String save(String command) {
        return SAVE.formatted(command);
    }

    private static String restore(String command) {
        return RESTORE.formatted(command);
    }
}
