"""Backups on the REAL local Docker engine: every kind of data is saved, damaged on purpose and put back.

  python -u tests/local/backup_restore.py [--jar backend/target/cloudbase-backend-0.0.1-SNAPSHOT.jar]

Uses real_stack.py's platform, so the same rules apply: it refuses to run when CloudBase names already exist on this
machine and removes everything it created.
"""
import argparse
import gzip
import io
import sys
import tarfile
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor

import real_stack as rs
from real_stack import api, check, docker, wait, PASSWORD, ADMIN, ROOT

DISK = '/mnt/docker-desktop-disk'
PG = 'psql -qtA -v ON_ERROR_STOP=1 -U cbuser -d "$POSTGRES_DB" -c "{}"'
MY = 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -N -uroot "$MYSQL_DATABASE" -e "{}"'
MO = 'mongosh --quiet -u cbuser -p "$MONGO_INITDB_ROOT_PASSWORD" --authenticationDatabase admin shop --eval "{}"'
RE = 'REDISCLI_AUTH=PASSWORD redis-cli --no-auth-warning {}'

# write, read, damage (including something new that must be gone after the restore)
KINDS = {
    'POSTGRESQL': (PG.format("create table t(v text); insert into t values ('kept-1')"), PG.format('select v from t'),
                   PG.format("drop table t; create table extra(x int)"), PG.format("select count(*) from pg_tables where tablename='extra'")),
    'MYSQL': (MY.format("create table t(v text); insert into t values ('kept-1')"), MY.format('select v from t'),
              MY.format("drop table t; create table extra(x int)"), MY.format("select count(*) from information_schema.tables where table_name='extra'")),
    'MONGODB': (MO.format("db.t.insertOne({{v:'kept-1'}}).acknowledged").replace('{{', '{').replace('}}', '}'), MO.format('db.t.findOne().v'),
                MO.format("db.t.drop(); db.extra.insertOne({x:1}).acknowledged"), MO.format('db.extra.countDocuments()')),
    'REDIS': (RE.format('set v kept-1'), RE.format('get v'), RE.format('mset v damaged extra 1'), RE.format('exists extra')),
    'FILES': ('mkdir -p /data/sub && echo kept-1 > /data/sub/v', 'cat /data/sub/v', 'rm -r /data/sub; echo 1 > /data/extra',
              'test -e /data/extra && echo 1 || echo 0'),
}


def create(tn, kind):
    body = ({'name': 'files', 'sourceType': 'DOCKER', 'sourceDetails': {'imageName': 'nginx', 'imageTag': '1.27-alpine', 'containerPort': 80},
             'volume': {'mountPath': '/data', 'sizeGb': 1}, 'quota': {'memoryMb': 64, 'cpuMilli': 100, 'storageGb': 1}} if kind == 'FILES' else
            # The names people give: "postgres" and "mysql" are also databases of the server itself.
            {'name': 'postgres' if kind == 'POSTGRESQL' else kind.lower(), 'sourceType': 'DATABASE', 'sourceDetails': {'dbType': kind},
             'quota': {'memoryMb': 512, 'cpuMilli': 500, 'storageGb': 1}})
    code, svc = api('POST', f"/api/projects/{tn['pid']}/services", body, tn['token'])
    if code != 201:
        raise RuntimeError(f'create {kind}: {code} {svc}')
    sid = svc['id']
    wait(lambda: api('GET', f'/api/projects/services/{sid}', token=tn['token'])[1]['status'] in ('RUNNING', 'FAILED'), 240)
    return sid, api('GET', f'/api/projects/services/{sid}', token=tn['token'])[1]


def sh(container, command):
    return docker('exec', container, 'sh', '-c', command, check_rc=False, timeout=60)


def backups(sid, token):
    return api('GET', f'/api/projects/services/{sid}/backups', token=token)[1]


def settled(sid, token):
    wait(lambda: all(b['status'] in ('READY', 'FAILED') for b in backups(sid, token)), 150)
    return backups(sid, token)


def raw(path, token):
    req = urllib.request.Request(f"http://127.0.0.1:{rs.ports['api']}{path}", headers={'Authorization': 'Bearer ' + token})
    try:
        r = urllib.request.urlopen(req, timeout=60)
    except urllib.error.HTTPError as e:
        return e.code, e.headers, e.read()
    return r.status, r.headers, r.read()


def looks_right(kind, data):
    if kind == 'POSTGRESQL':
        return data[:5] == b'PGDMP'
    if kind == 'REDIS':
        return data[:5] == b'REDIS'
    if kind == 'FILES':
        return './sub/v' in tarfile.open(fileobj=io.BytesIO(data)).getnames()
    return b'kept-1' in gzip.decompress(data) if kind == 'MYSQL' else len(data) > 50


def journey(kind, tn, other):
    """One kind of data from first write to restored; several run at the same time."""
    token, found = tn['token'], []
    say = lambda name, ok, detail='': found.append((f'[{kind}] {name}', ok, detail))
    sid, svc = create(tn, kind)
    say('deploys', svc['status'] == 'RUNNING',
        [d.get('errorMessage') for d in api('GET', f'/api/projects/services/{sid}/deployments', token=token)[1]])
    if svc['status'] != 'RUNNING':
        return sid, found
    box = svc['containerName']
    secret = api('GET', f'/api/projects/services/{sid}/db-connection', token=token)[1]['password'] if kind == 'REDIS' else ''
    write, read, damage, extra = (command.replace('PASSWORD ', secret + ' ') if kind == 'REDIS' else command for command in KINDS[kind])
    ready = wait(lambda: sh(box, read) == 'kept-1' or (sh(box, write), False)[1], 90, 2)
    say('data is written', ready, sh(box, read))
    if kind == 'POSTGRESQL':
        code, _ = api('POST', f'/api/projects/services/{sid}/backups', {}, other['token'])
        say('another customer cannot back it up', code in (403, 404), code)
    code, made = api('POST', f'/api/projects/services/{sid}/backups', {}, token)
    say('a backup starts', code == 202, (code, made))
    if code != 202:
        return sid, found
    first = settled(sid, token)[0]
    say('it is ready and has a size', first['status'] == 'READY' and first['sizeBytes'] > 0, first)
    if first['status'] != 'READY':
        return sid, found
    code, headers, data = raw(f"/api/projects/services/{sid}/backups/{first['id']}/file", token)
    say('it downloads complete', code == 200 and len(data) == first['sizeBytes'], (code, len(data)))
    say('the file is what its tool expects', looks_right(kind, data))
    if kind == 'POSTGRESQL':
        for method, path in (('GET', '/file'), ('POST', '/restore'), ('DELETE', '')):
            code = api(method, f"/api/projects/services/{sid}/backups/{first['id']}{path}", {} if method == 'POST' else None, other['token'])[0]
            say(f'another customer cannot {method} it', code in (403, 404), code)
    sh(box, damage)
    say('the data is damaged', sh(box, read) != 'kept-1' and sh(box, extra) == '1', (sh(box, read), sh(box, extra)))
    code, _ = api('POST', f"/api/projects/services/{sid}/backups/{first['id']}/restore", {}, token)
    say('a restore starts', code == 202, code)
    after = settled(sid, token)
    restored = next(b for b in after if b['id'] == first['id'])
    say('it reports success', restored['restoredAt'] and not restored['message'], restored)
    say('the data is back', wait(lambda: sh(box, read) == 'kept-1', 40), sh(box, read))
    say('what was added later is gone', sh(box, extra) == '0', sh(box, extra))
    safety = next((b for b in after if b['kind'] == 'BEFORE_RESTORE'), None)
    say('the state before the restore was saved', safety and safety['status'] == 'READY', safety)
    say('the service runs', api('GET', f'/api/projects/services/{sid}', token=token)[1]['status'] == 'RUNNING')
    api('POST', f"/api/projects/services/{sid}/backups/{safety['id']}/restore", {}, token)
    settled(sid, token)
    say('a restore can be undone', wait(lambda: sh(box, extra) == '1', 40), sh(box, extra))
    code, _ = api('DELETE', f"/api/projects/services/{sid}/backups/{first['id']}", token=token)
    say('a backup can be deleted', code == 204 and first['id'] not in [b['id'] for b in backups(sid, token)], code)
    return sid, found


def files_on_host():
    return docker('run', '--rm', '-v', f'{rs.VOLUME_ROOT}:/r:ro', 'alpine:3.20', 'sh', '-c',
                  'find /r/.backups -type f; stat -c "%a" $(find /r/.backups -type f) 2>/dev/null | sort -u | sed "s/^/mode /"')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--jar', default=str(ROOT / 'backend/target/cloudbase-backend-0.0.1-SNAPSHOT.jar'))
    ap.add_argument('--only', help='one kind: ' + ', '.join(KINDS))
    args = ap.parse_args()
    kinds = [args.only] if args.only else list(KINDS)
    rs.preflight()
    # Docker Desktop's /tmp is a small memory disk, and backups refuse a disk that is nearly full.
    rs.VOLUME_ROOT = f'{DISK}/{rs.RUN}'
    tenants = []
    try:
        rs.platform(args.jar)
        rs.start_guard()
        admin = api('POST', '/api/auth/login', {'email': ADMIN, 'password': PASSWORD})[1]['token']
        # One account each: the deploy limit is per account.
        tenants = [rs.tenant('tenant' + k.lower(), admin) for k in kinds]
        stranger = rs.tenant('stranger', admin)
        with ThreadPoolExecutor(len(kinds)) as pool:
            done = list(pool.map(lambda kt: journey(kt[0], kt[1], stranger), zip(kinds, tenants)))
        for _, found in done:
            for name, ok, detail in found:
                check(name, ok, detail)
        files = files_on_host()
        check('backup files are readable by the server only', 'mode 600' in files and files.count('mode ') == 1, files[-200:])
        check('no helper container is left', not docker('ps', '-aq', '--filter', 'name=^cb-(task|file)-'))
        for (sid, _), tn in zip(done, tenants):
            api('DELETE', f'/api/projects/services/{sid}', token=tn['token'])
        check('deleting a service deletes its backups', wait(lambda: '/.backups/' not in files_on_host(), 60, 3), files_on_host()[:300])
    finally:
        log = docker('logs', rs.RUN + '-api', check_rc=False)
        for line in log.splitlines():
            if 'ackup' in line or 'estor' in line and 'WARN' in line:
                print('   ', line[:400])
        rs.cleanup(tenants)
        docker('run', '--rm', '-v', f'{DISK}:/t', 'alpine:3.20', 'rm', '-rf', f'/t/{rs.RUN}', check_rc=False)
    print(f'{sum(rs.results)}/{len(rs.results)} backup checks passed (real engine)')
    return 0 if rs.results and all(rs.results) else 1


if __name__ == '__main__':
    sys.exit(main())
