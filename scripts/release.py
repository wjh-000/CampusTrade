"""从白名单打包。排除本地数据库、配置密钥、日志、IDE 状态及依赖目录。"""
import argparse
import html
import re
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

from markdown_it import MarkdownIt

root = Path(__file__).resolve().parents[1]
docs = root / 'docs'


def render():
    md = MarkdownIt('commonmark', {'html': False}).enable('table')
    nav, pages = [], []
    for i, filename in enumerate(sorted(docs.glob('0*.md')), 1):
        source = filename.read_text(encoding='utf-8')
        title = html.escape(source.splitlines()[0].strip('# '))
        nav.append(f'<a href="#part{i}">{title}</a>')
        body = md.render(source)
        # 把每道题的回答折叠起来，练习时先口述，再对照。
        if filename.name.startswith('03'):
            body = re.sub(r'<h3>(.*?)</h3>\s*(.*?)(?=<h[123]>|\Z)',
                          r'<details><summary>\1</summary>\2</details>', body, flags=re.S)
        pages.append(f'<article id="part{i}">{body}</article>')
    template = (root / 'scripts/reader.html').read_text(encoding='utf-8')
    output = template.replace('<!--NAV-->', ''.join(nav)).replace('<!--BODY-->', ''.join(pages))
    (root / '学习手册.html').write_text(output, encoding='utf-8')


def pack(destination):
    include = ['pom.xml', 'mvnw', 'mvnw.cmd', '.mvn', '.dockerignore', '.gitignore', '.gitattributes',
               'AGENTS.md', 'preview.cmd', 'share.cmd', 'stop-share.cmd',
               '.github/workflows/compose.yml', 'Dockerfile', 'Dockerfile.railway', 'railway.json', 'ops/start-railway.sh', 'compose.yaml', 'compose.plus.yaml', 'compose.prod.yaml', 'ops/Caddyfile', 'build.cmd', 'run.cmd', 'campus-trade.jar',
               'README.md', '学习手册.html', 'src', 'docs', 'scripts', 'web/src', 'web/public',
               'web/index.html', 'web/package.json', 'web/package-lock.json', 'web/vite.config.ts',
               'web/tsconfig.json']
    if not destination.resolve().is_relative_to(root.parent):
        raise ValueError('请将压缩包保存在工作区')
    temp = destination.with_suffix('.tmp.zip')
    with ZipFile(temp, 'w', ZIP_DEFLATED, compresslevel=5) as output:
        for entry in include:
            source = root / entry
            for f in sorted(source.rglob('*')) if source.is_dir() else [source]:
                if f.is_dir() or 'node_modules' in f.parts or '__pycache__' in f.parts or f.name.startswith('.env') or f.is_symlink():
                    continue
                output.write(f, 'CampusTrade/' + f.relative_to(root).as_posix())
    with ZipFile(temp) as check:
        assert check.testzip() is None
        print(len(check.namelist()), 'files, CRC OK')
    temp.replace(destination)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--name', default='CampusTrade.zip')
    args = parser.parse_args()
    if not re.fullmatch(r'CampusTrade[.a-zA-Z0-9_-]*[.]zip', args.name):
        parser.error('使用 CampusTrade 开头的 zip 文件名')
    render()
    pack(root.parent / args.name)
