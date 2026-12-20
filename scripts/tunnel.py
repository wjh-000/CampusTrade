"""受邀体验的临时 HTTPS 入口。使用系统 OpenSSH 的匿名模式，不读取用户的 SSH 密钥。"""
import http.client
import shutil
from pathlib import Path
import uuid
from urllib.request import HTTPRedirectHandler, ProxyHandler, build_opener, Request
import re
import subprocess
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]
WORK = ROOT/'tmp/share'


def available_routes():
    routes = []
    if shutil.which('node') and (ROOT/'tmp/line/node_modules/tunnelmole/dist/src/index.js').is_file():
        routes.append('tunnelmole')
    if shutil.which('ssh'):
        routes.append('localhost')
    return routes


def open_tunnel(site, route='localhost'):
    url = urlsplit(site)
    if route == 'tunnelmole':
        with (WORK/'tunnel.log').open('w') as log:
            return subprocess.Popen(['node','--dns-result-order=ipv4first',str(ROOT/'scripts/relay.cjs'),url.hostname],
                                    cwd=WORK,stdout=log,stderr=subprocess.STDOUT,stdin=subprocess.DEVNULL)
    # 使用单独的主机记录文件，首次信任后拒绝主机密钥变化。
    command = ['ssh','-F','none','-T','-o','BatchMode=yes','-o','IdentityAgent=none',
               '-o','PubkeyAuthentication=no','-o','UserKnownHostsFile=known_hosts',
               '-o','StrictHostKeyChecking=accept-new','-o','ExitOnForwardFailure=yes',
               '-o','ConnectTimeout=15','-o','ServerAliveInterval=30','-o','ServerAliveCountMax=3',
               '-R',f'80:{url.hostname}:{url.port}','nokey@localhost.run']
    with (WORK/'tunnel.log').open('w') as log:
        return subprocess.Popen(command,cwd=WORK,stdout=log,stderr=subprocess.STDOUT,
                                stdin=subprocess.DEVNULL)


def public_url():
    with (WORK/'tunnel.log').open('rb') as log:
        log.seek(max(0, log.seek(0, 2) - 128 * 1024))
        text = log.read().decode('utf8', errors='replace')
    direct = re.findall(r'^CampusTrade route (https://[a-zA-Z0-9-]+\.tunnelmole\.(?:net|com))\s*$',text,re.M)
    if direct:
        return direct[-1]
    urls=re.findall(r'tunneled with tls termination, (https://[a-zA-Z0-9-]+\.(?:app\.)?(?:lhr\.life|localhost\.run|lhr\.rocks|lhr\.link))\b',text)
    return urls[-1] if urls else None

class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def probe(url, timeout=10):
    """用无凭据的请求核对隧道出口。拒绝跳转、错误页和其他进程。"""
    client = build_opener(ProxyHandler({}), NoRedirect())
    req = Request(url + '/invite/status', headers={'Cache-Control': 'no-cache'})
    try:
        with client.open(req, timeout=timeout) as response:
            value = response.read(64).decode('ascii')
            if response.status == 200 and str(uuid.UUID(value)) == value:
                return value
    except (OSError, ValueError, http.client.HTTPException):
        pass
    return None


class Tunnel:
    """只显示最近核验通过的地址。退出或持续不可达时退避重连。"""
    def __init__(self, site, instance, routes=('localhost',)):
        self.routes = tuple(routes)
        self.index = 0
        self.latency = None
        self.site = site
        self.instance = instance
        self.process = None
        self.url = None
        self.candidate = None
        self.next_check = 0
        self.started = 0
        self.retry_at = 0
        self.delay = 5
        self.failures = 0

    def close(self):
        if self.process and self.process.poll() is None:
            self.process.terminate()
            try:
                self.process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait()
        self.process = None
        self.url = self.candidate = None
        self.failures = 0

    def reconnect(self, now):
        self.close()
        self.index = (self.index + 1) % len(self.routes)
        self.latency = None
        self.retry_at = now + self.delay
        self.delay = min(120, self.delay * 2)

    def update(self, now):
        if self.process is None:
            if now >= self.retry_at:
                try:
                    self.process = open_tunnel(self.site, self.routes[self.index])
                    self.started = now
                except OSError:
                    self.reconnect(now)
            return
        if self.process.poll() is not None:
            self.reconnect(now)
            return
        candidate = public_url()
        if candidate != self.candidate:
            self.url = None
            self.candidate = candidate
            self.failures = self.next_check = 0
            # 先撤下旧码，再开始可能耗时的网络检查。
            return
        if not candidate:
            if now - self.started >= 60:
                self.reconnect(now)
            return
        if now < self.next_check:
            return
        from time import monotonic
        start = monotonic()
        result = probe(candidate)
        self.latency = round((monotonic()-start)*1000)
        if result == self.instance and self.process.poll() is None and public_url() == candidate:
            self.url = candidate
            self.failures = 0
            self.delay = 5
            self.next_check = now + 25
        else:
            self.url = None
            self.next_check = now + 8
            self.failures += 1
            if self.failures >= 3:
                self.reconnect(now)
