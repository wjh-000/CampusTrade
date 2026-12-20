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
from tunnel import open_tunnel, public_url
from urllib.request import build_opener, ProxyHandler, Request
from urllib.error import HTTPError

ROOT = Path(__file__).resolve().parents[1]
WORK = ROOT / 'tmp' / 'share'
PORT = 18100
http = build_opener(ProxyHandler({}))


def address():
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        s.connect(('1.1.1.1', 443))
        return s.getsockname()[0]


def publish(links,key,name,url):
    links[name] = url+'/#'+key
    (WORK/'links.json').write_text(json.dumps(links,indent=2),encoding='utf8')
    print(name,links[name],flush=True)
    if shutil.which('node') and (ROOT/'web/node_modules/qrcode').is_dir():
        subprocess.run(['node','-e',"""const qr=require('./web/node_modules/qrcode')
            process.stdin.on('data',d=>qr.toFile(process.argv[1],d.toString(),{width:600}))""",
            str(WORK/(name+'.png'))],input=links[name].encode(),cwd=ROOT,timeout=12)


    # 本地查看页会跟随匿名域名轮换。邀请和二维码不写入网页项目目录。
    cards = ''.join(f'<article><h2>{label}</h2><a href="{links[k]}">打开体验站</a><p>{links[k]}</p>'
                    + (f'<img width="264" src="{k}.png?v={time.time()}">' if (WORK/(k+'.png')).exists() else '')
                    + '</article>' for k,label in [('public','异地 · HTTPS'),('lan','同一 Wi-Fi')] if k in links)
    html = f"""<!DOCTYPE html><html lang="zh"><meta charset="utf-8">
    <meta name="viewport" content="width=device-width,initial-scale=1"><meta http-equiv="refresh" content="20">
    <title>CampusTrade · 当前邀请</title><style>
    body{{background:#eff5f2;color:#153e37;max-width:860px;margin:6vh auto;padding:18px;font:16px/1.6 system-ui}}
    main{{display:flex;flex-wrap:wrap;gap:20px}}article{{flex:1 1 280px;background:white;border-radius:16px;padding:22px}}
    p{{overflow-wrap:anywhere;font:14px/1.6 monospace}}a{{color:#00735c}}img{{display:block;margin:auto;max-width:100%}}
    </style><h1>CampusTrade · 当前邀请</h1>本次截止 {links['expires']}（本机时间）。只用虚拟资料和临时密码。
    <br>公网网址会自动轮换，本页每 20 秒刷新。请复制完整链接或扫描最新二维码。<main>{cards}</main></html>"""
    (WORK/'index.html').write_text(html,encoding='utf8')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--public', action='store_true', help='同时启动 localhost.run 临时隧道')
    parser.add_argument('--ip', default=None)
    parser.add_argument('--minutes', type=int, default=240, choices=range(5, 481), metavar='5-480')
    args = parser.parse_args()
    ip = ipaddress.IPv4Address(args.ip or address())
    if not any(ip in ipaddress.ip_network(n) for n in ('10.0.0.0/8','172.16.0.0/12','192.168.0.0/16')):
        raise SystemExit('请指定本机局域网 IPv4 地址')
    site = f'http://{ip}:{PORT}'
    WORK.mkdir(parents=True,exist_ok=True)
    with socket.socket() as s:
        s.bind((str(ip),PORT))
    for name in ['stop','links.json','lan.png','public.png','index.html']:
        (WORK/name).unlink(missing_ok=True)
    key = secrets.token_hex(24)
    deadline = time.time()+args.minutes*60
    links = dict(expires=time.strftime('%Y-%m-%d %H:%M:%S',time.localtime(deadline)))
    children = []
    env = dict(os.environ, TRADE_INVITE_KEY=key, JWT_SECRET=secrets.token_hex(32))
    try:
        with (WORK/'app.log').open('w') as out:
            app = subprocess.Popen(['java','-Xmx512m','-jar','campus-trade.jar',
                '--spring.profiles.active=local','--trade.invited=true','--trade.seed=true',
                '--spring.datasource.url=jdbc:h2:mem:share;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1',
                '--springdoc.api-docs.enabled=false','--springdoc.swagger-ui.enabled=false',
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
        publish(links,key,'lan',site)
        retry_at = 0
        attempts = 0
        tunnel = None
        while time.time()<deadline and not (WORK/'stop').exists() and app.poll() is None:
            if args.public and (not tunnel or tunnel.poll() is not None) and attempts<3 and time.time() >= retry_at:
                attempts+=1
                retry_at = time.time() + 90 * attempts
                if not shutil.which('ssh'):
                    print('请安装 OpenSSH 客户端，当前仅局域网开放',flush=True)
                    attempts=3
                else:
                    tunnel=open_tunnel(site)
                    children.append(tunnel)
            if tunnel and tunnel.poll() is None:
                url = public_url()
                if url and not links.get('public','').startswith(url):
                    publish(links,key,'public',url)
            if tunnel and tunnel.poll() is not None:
                if links.pop('public',None):
                    (WORK/'public.png').unlink(missing_ok=True)
                    publish(links,key,'lan',site)
                print('隧道已退出，详见 tmp/share/tunnel.log。局域网仍可使用。', flush=True)
                tunnel = None
            time.sleep(2)
    finally:
        for child in reversed(children):
            if child.poll() is None:
                child.terminate()
                child.wait(timeout=10)
        for name in ('links.json','lan.png','public.png','index.html'):
            (WORK/name).unlink(missing_ok=True)
        print('分享已停止，旧链接失效。',flush=True)


if __name__ == '__main__':
    main()
