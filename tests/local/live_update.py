"""Updating a running app on the REAL local Docker engine (real Portainer, Nginx Proxy Manager, API JAR, egress guard):
visitors keep getting answers while a new version replaces the old one, and a broken version never reaches them.

  python -u tests/local/live_update.py [--jar backend/target/cloudbase-backend-0.0.1-SNAPSHOT.jar]

Uses real_stack.py's platform, so the same rules apply: it refuses to run when CloudBase names already exist on this
machine and removes everything it created.
"""
import argparse
import subprocess
import sys
import threading
import time

import real_stack as rs
from real_stack import api, check, docker, note, wait, PASSWORD, ADMIN, ROOT


class Visitors:
    """Asks for the front page again and again through the proxy, as browsers would, and keeps every answer."""

    def __init__(self, host, threads=4):
        self.host, self.answers, self.stop = host, [], threading.Event()
        self.threads = [threading.Thread(target=self.visit, daemon=True) for _ in range(threads)]

    def visit(self):
        while not self.stop.is_set():
            r = subprocess.run(['curl', '-s', '-m', '10', '-w', '\n%{http_code}', '-H', f'Host: {self.host}',
                                f"http://127.0.0.1:{rs.ports['npm80']}/"], capture_output=True, text=True)
            body, _, code = r.stdout.rpartition('\n')
            self.answers.append((time.time(), code, 'v2' if 'It works' in body else 'v1' if 'nginx' in body else 'other'))

    def __enter__(self):
        [t.start() for t in self.threads]
        return self

    def __exit__(self, *_):
        self.stop.set()
        [t.join() for t in self.threads]

    def failed(self):
        return [a for a in self.answers if a[1] != '200' or a[2] == 'other']


def deploy(sid, token):
    code, dep = api('POST', f'/api/projects/services/{sid}/deploy', {}, token)
    if code != 202:
        raise RuntimeError(f'deploy: {code} {dep}')
    for _ in range(300):
        found = next(d for d in api('GET', f'/api/projects/services/{sid}/deployments', token=token)[1] if d['id'] == dep['id'])
        if found['status'] in ('SUCCESS', 'FAILED', 'CANCELLED'):
            return found
        time.sleep(1)
    return found


def use_image(sid, token, image, tag):
    code, body = api('PUT', f'/api/projects/services/{sid}', {'sourceDetails': {'imageName': image, 'imageTag': tag}}, token)
    if code != 200:
        raise RuntimeError(f'update: {code} {body}')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--jar', default=str(ROOT / 'backend/target/cloudbase-backend-0.0.1-SNAPSHOT.jar'))
    args = ap.parse_args()
    rs.preflight()
    tenants = []
    try:
        rs.platform(args.jar)
        rs.start_guard()
        admin = api('POST', '/api/auth/login', {'email': ADMIN, 'password': PASSWORD})[1]['token']
        tn = rs.tenant('tenanta', admin)
        tenants = [tn]
        token = tn['token']
        sid, dep, full = rs.deploy_service(tn, 'app')
        name, host = full['containerName'], full['subdomain']
        check('the first version deploys', dep.get('status') == 'SUCCESS', dep.get('errorMessage'))
        check('it answers at its address', wait(lambda: 'nginx' in rs.public(host), 60), rs.public(host)[:80])
        first = docker('inspect', '-f', '{{.Id}}', name)

        use_image(sid, token, 'httpd', '2.4-alpine')
        with Visitors(host) as v:
            time.sleep(2)
            started = time.time()
            dep = deploy(sid, token)
            note(f'update took {round(time.time() - started)} s')
            time.sleep(3)
        check('the new version deploys', dep['status'] == 'SUCCESS', dep.get('errorMessage'))
        failed = v.failed()
        note(f'{len(v.answers)} visits during the update, {len(failed)} failed')
        check('no visitor got an error during the update', len(v.answers) > 50 and not failed, failed[:5])
        kinds = [a[2] for a in sorted(v.answers)]
        check('visitors moved from the old to the new version', kinds[0] == 'v1' and kinds[-1] == 'v2', (kinds[0], kinds[-1]))
        check('the service runs in a container of its own again', docker('inspect', '-f', '{{.Id}}', name) != first)
        check('the temporary container is gone', not docker('ps', '-aq', '--filter', f'name=^{name}-next$'))

        use_image(sid, token, 'alpine', '3.20')  # ends at once: a version that crashes on start
        kept = docker('inspect', '-f', '{{.Id}}', name)
        with Visitors(host) as v:
            dep = deploy(sid, token)
            time.sleep(2)
        check('a version that crashes is reported as failed', dep['status'] == 'FAILED', dep['status'])
        check('and says that the previous one still runs', 'previous version is still running' in (dep.get('errorMessage') or ''), dep.get('errorMessage'))
        check('no visitor noticed the broken version', v.answers and not v.failed() and {a[2] for a in v.answers} == {'v2'}, v.failed()[:5])
        check('the running container was not touched', docker('inspect', '-f', '{{.Id}}', name) == kept)
        check('the service still shows as running', api('GET', f'/api/projects/services/{sid}', token=token)[1]['status'] == 'RUNNING')
        check('nothing of the broken version is left', not docker('ps', '-aq', '--filter', f'name=^{name}-next$'))
        code, _ = api('DELETE', f'/api/projects/services/{sid}', token=token)
        check('the service can be deleted', code == 204, code)
    finally:
        rs.cleanup(tenants)
    print(f'{sum(rs.results)}/{len(rs.results)} live update checks passed (real engine)')
    return 0 if rs.results and all(rs.results) else 1


if __name__ == '__main__':
    sys.exit(main())
