"""受邀体验的临时 HTTPS 入口。使用系统 OpenSSH 的匿名模式，不读取用户的 SSH 密钥。"""
from pathlib import Path
import re
import subprocess
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]
WORK = ROOT/'tmp/share'


def open_tunnel(site):
    url = urlsplit(site)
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
    text=(WORK/'tunnel.log').read_text(encoding='utf8',errors='replace')
    urls=re.findall(r'tunneled with tls termination, (https://[a-zA-Z0-9-]+\.(?:app\.)?(?:lhr\.life|localhost\.run|lhr\.rocks|lhr\.link))\b',text)
    return urls[-1] if urls else None
