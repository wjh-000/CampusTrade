"""发布无凭据的 Vue 静态构建到单独分支。不切换工作区、也不改动暂存区。"""
from pathlib import Path
import re
import sys
from concurrent.futures import ThreadPoolExecutor
from urllib.request import urlopen
import subprocess as sp
import os

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT/'web/dist/assets'
BRANCH = 'refs/heads/codex/web-cdn'


def git(*args, data=None):
    return sp.check_output(['git','-c','http.sslBackend=schannel','-c','http.lowSpeedLimit=50',
        '-c','http.lowSpeedTime=20',*args],cwd=ROOT,input=data,
        env=dict(os.environ,GIT_TERMINAL_PROMPT='0',GCM_INTERACTIVE='never')).decode().strip()


def tree(files):
    return git('mktree',data=''.join(files).encode())


def activate(revision):
    """在本机构建与 CDN 内容全部一致时，更新下次打包使用的清单。"""
    if not re.fullmatch('[0-9a-f]{40}',revision):
        raise ValueError('请输入完整提交号')
    def check(f):
        url = f'https://cdn.jsdelivr.net/gh/wjh-000/CampusTrade@{revision}/assets/{f.name}'
        with urlopen(url,timeout=35) as res:
            if res.headers.get('Access-Control-Allow-Origin') != '*' or res.read() != f.read_bytes():
                raise ValueError(f.name)
    with ThreadPoolExecutor(5) as pool:
        list(pool.map(check, ASSETS.iterdir()))
    manifest = ROOT/'src/main/resources/web-cdn.properties'
    entry = next(ASSETS.glob('index-*.js')).name
    manifest.write_text(f'revision={revision}\nentry={entry}\n',encoding='ascii',newline='\n')
    print('Verified CDN release',revision)


def publish():
    if (git('remote','get-url','--push','origin') != 'https://github.com/wjh-000/CampusTrade.git'
            or git('branch','--show-current') != 'main'
            or git('config','--local','--get','campustrade.syncIterations') != 'true'):
        sys.exit('请检查项目发布设置')
    files = []
    for f in sorted(ASSETS.iterdir()):
        if (not f.is_file() or f.is_symlink() or
                not re.fullmatch(r'[a-zA-Z0-9_.-]+-[a-zA-Z0-9_-]{8}\.(js|css|svg|webp)',f.name)):
            sys.exit('发现非预期的前端文件')
        if f.suffix != '.webp' and re.search(rb'gh[pousr]_[A-Za-z0-9]{25,}|github_pat_|PRIVATE KEY|#[a-f0-9]{48}|\.lhr\.life|trycloudflare\.com|[a-zA-Z]:\\Users\\',f.read_bytes()):
            sys.exit('检测到敏感信息，请人工检查')
        blob = git('hash-object','-w','--no-filters',str(f))
        files.append(f'100644 blob {blob}\t{f.name}\n')
    if len(list(ASSETS.glob('index-*.js'))) != 1 or len(list(ASSETS.glob('*.webp'))) != 12:
        sys.exit('请先完成前端构建')
    root = tree([f'040000 tree {tree(files)}\tassets\n'])
    print('Checked assets',len(files),root,flush=True)
    if '--activate' in sys.argv:
        activate(sys.argv[sys.argv.index('--activate') + 1])
        return
    if '--push' not in sys.argv:
        return
    head = git('ls-remote','origin',BRANCH)
    parent = []
    if head:
        prev = head.split()[0]
        git('fetch','--no-tags','origin',BRANCH)
        if git('rev-parse',prev+'^{tree}') == root:
            print('CDN revision',prev)
            return
        parent = ['-p',prev]
    revision = git('commit-tree',root,*parent,'-m','build: publish versioned CampusTrade web assets')
    git('push','origin',revision+':'+BRANCH)
    print('CDN revision',revision)


if __name__ == '__main__':
    publish()
