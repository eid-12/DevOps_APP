# Backups of customers' data

For databases and for apps with a volume. Code: `service/backup`.

| Part | Job |
|------|-----|
| `BackupService` | Access checks, what may start, the daily schedule, downloads |
| `BackupWorker` | Runs them, two at a time, under the service's lock; deletes old ones; closes what a restart cut off |
| `BackupHost` | Files on the host |
| `BackupRecipe` | The commands per engine |

## How

- One a day by itself while the service runs (looked at every 10 minutes), more on request.
- Each runs in a short-lived container with the engine's own image and tools, inside the database container's network, so it connects to `127.0.0.1` and the password never leaves the host. Scripts contain no user input; values arrive as environment variables.
- Files: `{volume root}/.backups/{owner}/{service}/{backup id}.*`, mode 600, outside every folder a customer's container can see.
- Kept: 7 daily and 5 others, at most 5 GB together, always the newest two. One backup is limited to 2 GB, and none is made while the host has less than 5 GB free.
- Deleted with the service.

## Restore

The current data is saved first (`BEFORE_RESTORE`); without that copy nothing is replaced.

| Kind | How |
|------|-----|
| PostgreSQL | Loaded into a second database, then the two are swapped, so a damaged file costs nothing |
| MySQL | File checked, schema dropped and loaded again |
| MongoDB | Every database but `admin`, `config` and `local` dropped and loaded again |
| Redis, volumes | Service stopped, files replaced, started again |

MySQL services made before 2026-12-26 with the name `mysql` keep their tables in MySQL's own schema. They can be backed up and downloaded, not restored in place.

## Limits

The files are on the same disk as the data. They help against mistakes and bad releases, not against the loss of the server: for that, customers download them, and the operator should copy `{volume root}/.backups` elsewhere.

`tests/local/backup_restore.py` saves, damages and restores all five kinds on a real engine.
