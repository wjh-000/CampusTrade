"""Windows 临时体验。只分享独立进程，关闭时一起结束隧道和内存库。"""
import argparse
import ipaddress
import json
import os
from pathlib import Path
import secrets
import shutil
import socket
import subprocess
import time
from tunnel import Tunnel, probe, available_routes
from urllib.request import build_opener, ProxyHandler, Request
from urllib.error import HTTPError

ROOT = Path(__file__).resolve().parents[1]
WORK = ROOT / 'tmp' / 'share'
PORT = 18100
http = build_opener(ProxyHandler({}))


def private_ip(value):
    return any(ipaddress.IPv4Address(value) in ipaddress.ip_network(n)
               for n in ('10.0.0.0/8','172.16.0.0/12','192.168.0.0/16'))


def address():
    # Windows 同时连了 VPN、虚拟交换机和 Wi-Fi 时，优先使用实际无线网卡。
    if os.name == 'nt':
        query = """Get-NetAdapter -Physical | Where-Object {
            $_.Status -eq 'Up' -and $_.NdisPhysicalMedium -in @(1,9,'Native802_11','WirelessLan')
        } | Get-NetIPAddress -AddressFamily IPv4 -AddressState Preferred |
            Select-Object -ExpandProperty IPAddress"""
        try:
            found = subprocess.check_output(
                ['powershell.exe','-NoProfile','-NonInteractive','-Command',query],
                timeout=8, stderr=subprocess.DEVNULL).decode('ascii').split()
            if len(found) == 1 and private_ip(found[0]):
                return found[0]
        except (subprocess.SubprocessError, ValueError, OSError):
            pass
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        s.connect(('1.1.1.1', 443))
        return s.getsockname()[0]


def java_binary():
    # Windows 的 javapath 可能只是启动器，直接管理真实 JVM，防止关闭时只退出父进程。
    java = shutil.which('java')
    if not java:
        raise SystemExit('需要安装 Java 17 或更高版本')
    if os.name != 'nt':
        return java
    properties = subprocess.run([java,'-XshowSettings:properties','-version'],
                                stdout=subprocess.PIPE,stderr=subprocess.STDOUT,
                                timeout=15,check=True).stdout
    for line in properties.decode('mbcs',errors='replace').splitlines():
        key, _, value = line.partition('=')
        if key.strip() == 'java.home':
            binary = Path(value.strip())/'bin'/'java.exe'
            if binary.is_file():
                return str(binary)
    raise SystemExit('无法定位实际 java.exe，请检查 Java 安装目录')


def write_atomic(path, content):
    # 浏览器读取时只能看到完整的上一版或新版。
    tmp = path.with_suffix(path.suffix+'.new')
    tmp.write_text(content,encoding='utf8')
    for attempt in range(5):
        try:
            tmp.replace(path)
            return
        except PermissionError:
            if attempt == 4:
                raise
            time.sleep(.1)


def publish(links, key, deadline, lan, public, enabled, latency=None):
    for name, base in (('lan', lan), ('public', public)):
        url = base + ('/?cdn=1#' if name == 'public' else '/#') + key if base else None
        if links.get(name) == url:
            continue
        png = WORK / (name+'.png')
        png.unlink(missing_ok=True)
        links.pop(name, None)
        if not url:
            continue
        links[name] = url
        qr = next((d/'node_modules/qrcode' for d in [ROOT/'tmp/line',ROOT/'web']
                   if (d/'node_modules/qrcode').is_dir()), None)
        if shutil.which('node') and qr:
            tmp = WORK / (name+'.new.png')
            try:
                subprocess.run(['node','-e',"""const qr=require(process.argv[2])
                    process.stdin.on('data',d=>qr.toFile(process.argv[1],d.toString(),{width:600}))""",
                    str(tmp),str(qr)],input=url.encode(),cwd=ROOT,timeout=10,check=True)
                tmp.replace(png)
            except (subprocess.SubprocessError, OSError):
                tmp.unlink(missing_ok=True)
                print('二维码生成失败，请复制完整链接。',flush=True)
        print(name, '已核验，打开 tmp/share/index.html 查看邀请',flush=True)

    state = dict(links, enabled=enabled, latency=latency, deadline=int(deadline*1000),
                 until=int((time.time()+45)*1000),
                 qr=[n for n in ('lan','public') if (WORK/(n+'.png')).exists()])
    write_atomic(WORK/'links.json',json.dumps(links,indent=2))
    write_atomic(WORK/'current.js','window.invitation('+json.dumps(state)+')')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--public', action='store_true', help='同时启动临时隧道')
    parser.add_argument('--route',choices=['auto','tunnelmole','localhost'],default='auto')
    parser.add_argument('--ip', default=None)
    parser.add_argument('--minutes', type=int, default=240, choices=range(5, 481), metavar='5-480')
    args = parser.parse_args()
    ip = ipaddress.IPv4Address(args.ip or address())
    if not private_ip(ip):
        raise SystemExit('请指定本机局域网 IPv4 地址')
    site = f'http://{ip}:{PORT}'
    WORK.mkdir(parents=True,exist_ok=True)
    with socket.socket() as s:
        s.bind((str(ip),PORT))
    for name in ['stop','links.json','lan.png','public.png','current.js']:
        (WORK/name).unlink(missing_ok=True)
    write_atomic(WORK/'current.js','window.invitation({})')
    write_atomic(WORK/'index.html',(ROOT/'scripts/invite.html').read_text(encoding='utf8'))
    tunnel = None
    key = secrets.token_hex(24)
    deadline = time.time()+args.minutes*60
    links = dict(expires=time.strftime('%Y-%m-%d %H:%M:%S',time.localtime(deadline)))
    children = []
    env = dict(os.environ, TRADE_INVITE_KEY=key, JWT_SECRET=secrets.token_hex(32))
    try:
        with (WORK/'app.log').open('w') as out:
            app = subprocess.Popen([java_binary(),'-Xmx512m','-jar','campus-trade.jar',
                '--spring.profiles.active=local','--trade.invited=true','--trade.seed=true',
                '--spring.datasource.url=jdbc:h2:mem:share;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1',
                '--springdoc.api-docs.enabled=false','--springdoc.swagger-ui.enabled=false',
                '--server.compression.enabled=true','--server.compression.min-response-size=1024',
                '--server.address='+str(ip),'--server.port='+str(PORT)],
                env=env,stdout=out,stderr=subprocess.STDOUT,cwd=ROOT)
            children.append(app)
        for _ in range(90):
            if app.poll() is not None:
                raise SystemExit('启动失败，请检查 tmp/share/app.log')
            try:
                http.open(site+'/api/config',timeout=2)
                raise SystemExit('访问控制未生效，拒绝分享')
            except HTTPError as e:
                if e.code==403:
                    break
                raise
            except OSError:
                time.sleep(1)
        else:
            raise SystemExit('启动超时')
        req = Request(site+'/api/config',headers={'Cookie':'ct_access='+key})
        with http.open(req,timeout=5) as res:
            if json.load(res)['data']['demo'] is not False:
                raise SystemExit('演示账号未关闭')
        instance = probe(site, 3)
        if not instance:
            raise SystemExit('未检测到新版分享服务，请重新构建 campus-trade.jar')
        if args.public:
            routes = [r for r in available_routes() if args.route in ('auto', r)]
            if routes:
                tunnel = Tunnel(site, instance, routes)
            else:
                print('未安装指定线路客户端，当前只开局域网。', flush=True)
        last = None
        heartbeat = 0
        while time.time() < deadline and not (WORK/'stop').exists() and app.poll() is None:
            now = time.monotonic()
            local = probe(site, 3) == instance
            if tunnel:
                if local:
                    tunnel.update(now)
                else:
                    tunnel.close()
            state = (site if local else None, tunnel.url if tunnel else None)
            if state != last or now >= heartbeat:
                publish(links, key, deadline, *state, tunnel is not None, tunnel.latency if tunnel else None)
                last = state
                heartbeat = now + 10
            time.sleep(2)
    finally:
        if tunnel:
            tunnel.close()
        for child in reversed(children):
            if child.poll() is None:
                child.terminate()
                child.wait(timeout=10)
        write_atomic(WORK/'current.js','window.invitation({})')
        for name in ('links.json','lan.png','public.png'):
            (WORK/name).unlink(missing_ok=True)
        print('分享已停止，旧链接失效。',flush=True)


if __name__ == '__main__':
    main()
