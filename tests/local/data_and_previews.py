"""Backups and branch previews through the API on the lab (real app and Postgres, simulated GitHub and Docker). Run on
a fresh lab. That the backup tools really save and restore data is proven by backup_restore.py on the real engine.
"""
import hashlib
import hmac
import json
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid
import zlib
from lab import request, state, connect_github, PASSWORD, ADMIN

results = []


def check(name, ok, detail=''):
    results.append(bool(ok))
    print(('PASS ' if ok else 'FAIL ') + name + ('' if ok or not detail else ' -- ' + str(detail)[:300]), flush=True)


def until(cond, seconds=30):
    end = time.time() + seconds
    while time.time() < end:
        if cond():
            return True
        time.sleep(0.4)
    return False


s = state()
env = json.loads(subprocess.check_output(['docker', 'inspect', s['prefix'] + '-api'], text=True))[0]['Config']['Env']
secret = next(e.split('=', 1)[1] for e in env if e.startswith('GITHUB_WEBHOOK_SECRET='))
mock = lambda *c: subprocess.check_output(['docker', 'exec', s['prefix'] + '-mock', *c], text=True)
sql = lambda q: subprocess.check_output(['docker', 'exec', s['prefix'] + '-db', 'psql', '-U', 'cloudbase', '-d', 'cloudbase', '-Atc', q], text=True).strip()
ops = lambda: json.loads(mock('node', '-e', "fetch('http://127.0.0.1:9000/_ops').then(r=>r.text()).then(console.log)"))
mock('touch', '/tmp/github-writable')
admin = request('POST', '/api/auth/login', {'email': ADMIN, 'password': PASSWORD})[1]['token']


def account(name):
    reg = request('POST', '/api/auth/register', {'name': name, 'email': f'{name}-{uuid.uuid4().hex[:6]}@cloudbase.test', 'password': PASSWORD})[1]
    request('PATCH', f"/api/admin/users/{reg['user']['id']}/deployment-access", {'enabled': True}, admin)
    return reg['token']


def hook(repo, branch, sha):
    raw = json.dumps({'action': 'completed', 'repository': {'html_url': 'https://github.com/' + repo, 'full_name': repo},
                      'workflow_run': {'name': 'CloudBase Deploy', 'head_branch': branch, 'head_sha': sha,
                                       'id': zlib.crc32((branch + sha).encode()), 'run_attempt': 1,
                                       'updated_at': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
                                       'conclusion': 'success', 'html_url': 'https://github.com/x'}}).encode()
    req = urllib.request.Request(s['api'] + '/api/webhooks/github', data=raw, method='POST', headers={
        'Content-Type': 'application/json', 'X-GitHub-Event': 'workflow_run',
        'X-Hub-Signature-256': 'sha256=' + hmac.new(secret.encode(), raw, hashlib.sha256).hexdigest()})
    return urllib.request.urlopen(req, timeout=30).status


t, stranger = account('owner'), account('stranger')
connect_github()
pid = request('POST', '/api/projects', {'name': 'data'}, t)[1]['id']
svc = lambda sid: request('GET', f'/api/projects/services/{sid}', token=t)[1]
deps = lambda sid: request('GET', f'/api/projects/services/{sid}/deployments', token=t)[1]

# ── Backups ──
code, db = request('POST', f'/api/projects/{pid}/services', {'name': 'db', 'sourceType': 'DATABASE', 'sourceDetails': {'dbType': 'POSTGRESQL'},
                   'quota': {'memoryMb': 128, 'cpuMilli': 100, 'storageGb': 1}}, t)
check('a database runs', until(lambda: svc(db['id'])['status'] == 'RUNNING'), svc(db['id'])['status'])
base = f"/api/projects/services/{db['id']}/backups"
check('it starts without backups', request('GET', base, token=t) == (200, []))
code, made = request('POST', base, {}, t)
check('a backup is accepted', code == 202, (code, made))
check('and becomes ready', until(lambda: request('GET', base, token=t)[1][0]['status'] == 'READY'), request('GET', base, token=t))
one = request('GET', base, token=t)[1][0]
for method, path in (('GET', ''), ('POST', ''), ('GET', f"/{one['id']}/file"), ('POST', f"/{one['id']}/restore"), ('DELETE', f"/{one['id']}")):
    code = request(method, base + path, {} if method == 'POST' else None, stranger)[0]
    check(f'another customer gets nothing from {method} backups{path[:1] and "/…"}{path[-8:] if path else ""}', code in (403, 404), code)
    check('  nor does someone signed out', request(method, base + path, {} if method == 'POST' else None)[0] in (401, 403))
req = urllib.request.Request(s['api'] + f"{base}/{one['id']}/file", headers={'Authorization': 'Bearer ' + t})
with urllib.request.urlopen(req, timeout=30) as r:
    data = r.read()
    check('the file downloads complete, as an attachment', len(data) == one['sizeBytes'] and 'attachment' in r.headers['Content-Disposition'], r.headers)
code, _ = request('POST', f"{base}/{one['id']}/restore", {}, t)
check('a restore is accepted', code == 202, code)
check('it finishes, with a safety copy', until(lambda: [b['kind'] for b in request('GET', base, token=t)[1] if b['status'] == 'READY'] == ['BEFORE_RESTORE', 'MANUAL']),
      request('GET', base, token=t))
secrets = sql(f"select env_vars->'DB_PASSWORD'->>'value' from services where id='{db['id']}'")
scripts = [' '.join(o['body'].get('Cmd', [])) for o in ops() if o['op'] == 'create' and o['name'].startswith('cb-task-')]
check('no password is part of a script', scripts and secrets and not any(secrets in x for x in scripts), len(scripts))
check('helpers join only the database\'s own network', all(o['body']['HostConfig']['NetworkMode'] in ('none', f"container:{db['containerName']}")
      for o in ops() if o['op'] == 'create' and o['name'].startswith(('cb-task-', 'cb-file-'))))
code, _ = request('DELETE', f"{base}/{one['id']}", token=t)
check('a backup can be deleted', code == 204 and len(request('GET', base, token=t)[1]) == 1, code)

# ── Previews ──
repo = 'local-qa/preview-app'
code, app = request('POST', f'/api/projects/{pid}/services', {'name': 'app', 'sourceType': 'GITHUB', 'sourceDetails': {
    'repositoryUrl': 'https://github.com/' + repo, 'branch': 'main', 'runtime': 'node'},
    'envVars': [{'key': 'MODE', 'value': 'live', 'isSecret': False}], 'quota': {'memoryMb': 64, 'cpuMilli': 50, 'storageGb': 0}}, t)
sid = app['id']
until(lambda: svc(sid)['status'] not in ('PENDING', 'BUILDING', 'DEPLOYING'))
sql(f"update services set custom_domain='app.cloudbase.test', custom_domain_verified_at=now() where id='{sid}'")
hook(repo, 'main', 'a' * 40)
check('the live service runs', until(lambda: deps(sid)[0]['status'] == 'SUCCESS'), deps(sid)[:1])
make = lambda branch, token=t, of=sid: request('POST', f'/api/projects/services/{of}/previews', {'branch': branch}, token)
check('a branch that does not exist is refused', make('missing')[0] == 404)
check('another customer cannot preview it', make('feature/x', stranger)[0] in (403, 404))
code, prev = make('feature/x')
check('a preview is created', code == 201 and prev.get('previewOf') == sid, (code, prev))
vid = prev['id']
check('it has an address of its own', prev['subdomain'] and prev['subdomain'] != app['subdomain'])
check('it copies the variables', prev['envVars'].get('MODE', {}).get('value') == 'live', prev['envVars'])
check('GitHub is asked to build the branch', any(o['op'] == 'dispatch' and o['ref'] == 'feature/x' for o in ops()), [o for o in ops() if o['op'] == 'dispatch'])
check('it does not deploy before that build', deps(vid) == [] and svc(vid)['status'] == 'PENDING', (deps(vid), svc(vid)['status']))
check('deploying it by hand is refused until then', request('POST', f'/api/projects/services/{vid}/deploy', {}, t)[0] == 409)
check('publishing it is refused until then', request('POST', f'/api/projects/services/{vid}/publish', {}, t)[0] == 409)
check('the same branch twice is refused', make('feature/x')[0] == 409)
check('a preview of a preview is refused', make('other', t, vid)[0] == 400)
live_before = len(deps(sid))
# The lab has one public test name; the preview takes it over so that its deploy can be verified.
sql(f"update services set custom_domain=null, custom_domain_verified_at=null where id='{sid}'")
sql(f"update services set custom_domain='app.cloudbase.test', custom_domain_verified_at=now() where id='{vid}'")
hook(repo, 'feature/x', 'b' * 40)
check('the build of the branch deploys the preview', until(lambda: deps(vid) and deps(vid)[0]['status'] == 'SUCCESS'), deps(vid)[:1])
check('and not the live service', len(deps(sid)) == live_before)
check('another customer cannot publish it', request('POST', f'/api/projects/services/{vid}/publish', {}, stranger)[0] in (403, 404))
sql(f"update services set custom_domain=null, custom_domain_verified_at=null where id='{vid}'")
sql(f"update services set custom_domain='app.cloudbase.test', custom_domain_verified_at=now() where id='{sid}'")
code, dep = request('POST', f'/api/projects/services/{vid}/publish', {}, t)
check('publishing starts a deploy of the live service', code == 202 and dep['serviceId'] == sid and dep['imageTag'] == 'b' * 7, (code, dep))
check('the live service runs the tried version', until(lambda: deps(sid)[0]['status'] == 'SUCCESS') and svc(sid)['sourceDetails']['imageTag'] == 'b' * 7, deps(sid)[:1])
# Another account: this one has used up its deploys for the next minutes.
t2 = account('second')
connect_github()
pid2 = request('POST', '/api/projects', {'name': 'many'}, t2)[1]['id']
many = request('POST', f'/api/projects/{pid2}/services', {'name': 'many', 'sourceType': 'GITHUB', 'sourceDetails': {
    'repositoryUrl': 'https://github.com/local-qa/many', 'branch': 'main', 'runtime': 'node'},
    'quota': {'memoryMb': 64, 'cpuMilli': 50, 'storageGb': 0}}, t2)[1]['id']
codes = [make(b, t2, many)[0] for b in ('b1', 'b2', 'b3', 'b4')]
check('a service has at most three previews', codes == [201, 201, 201, 409], codes)
check('a preview can be deleted', request('DELETE', f'/api/projects/services/{vid}', token=t)[0] == 204)
check('deleting the live service leaves its previews as ordinary services', request('DELETE', f'/api/projects/services/{sid}', token=t)[0] == 204
      and all(x['previewOf'] is None for x in request('GET', f'/api/projects/{pid}', token=t)[1]['services']))
mock('rm', '-f', '/tmp/github-writable')
print(f'{sum(results)}/{len(results)} backup and preview checks passed (simulated GitHub and Docker)')
sys.exit(0 if all(results) else 1)
