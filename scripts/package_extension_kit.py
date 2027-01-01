#!/usr/bin/env python3
"""从社区应用的同一构建拆出独立普通库，供行业项目在空目录离线编译。"""

import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parents[1]
VERSION = '0.1.2'


def digest(path):
    """对最终制品字节取摘要。"""
    return hashlib.sha256(path.read_bytes()).hexdigest()


def archive(path, files):
    """去除构建时间差异，按文件名稳定打包，同时写入类路径扫描所需的目录。"""
    with ZipFile(path, 'x') as jar:
        for folder in sorted({str(p) + '/' for name in files for p in Path(name).parents if str(p) != '.'}):
            jar.writestr(ZipInfo(folder), b'')
        for name, content in sorted(files.items()):
            jar.writestr(ZipInfo(name), content, compress_type=ZIP_DEFLATED)


def package(source, target, include_web=False):
    """拆分公开接口、运行库、装配入口、数据迁移和只在编译时使用的测试套件。"""
    target.mkdir(parents=True, exist_ok=False)
    libraries = target / 'lib'
    libraries.mkdir()
    jars = {name: {} for name in ('sdk-api', 'platform-runtime', 'platform-starter', 'core-migrations')}
    with ZipFile(source) as boot:
        for name in boot.namelist():
            if name.endswith('/'):
                continue
            if name.startswith('BOOT-INF/lib/') and name.endswith('.jar'):
                dependency = libraries / Path(name).name
                if dependency.exists():
                    raise ValueError('存在重名运行依赖')
                dependency.write_bytes(boot.read(name))
            if not name.startswith('BOOT-INF/classes/'):
                continue
            key = name.removeprefix('BOOT-INF/classes/')
            kind = next((kind for prefix, kind in [('com/contentaiops/sdk/', 'sdk-api'),
                         ('com/contentaiops/starter/', 'platform-starter'), ('db/migration/', 'core-migrations')]
                         if key.startswith(prefix)), 'platform-runtime')
            jars[kind][key] = boot.read(name)
    for kind, files in jars.items():
        if not files:
            raise ValueError('缺少制品 ' + kind)
        archive(libraries / (kind + '.jar'), files)
    with tempfile.TemporaryDirectory(dir=target) as work:
        subprocess.run(['javac', '--release', '21', '-encoding', 'UTF-8', '-proc:none', '-classpath',
                        str(libraries / 'sdk-api.jar'), '-d', work, str(ROOT / 'extensions/testkit/RuleContract.java')], check=True)
        archive(target / 'sdk-testkit.jar', {str(p.relative_to(work)): p.read_bytes() for p in Path(work).rglob('*.class')})
    for name in ['LICENSE', 'contracts/openapi.yaml', 'extensions/assemble.py']:
        (target / Path(name).name).write_bytes((ROOT / name).read_bytes())
    if include_web:
        import shutil
        if not (ROOT / 'web/dist/index.html').is_file():
            raise ValueError('请先构建 Web 宿主')
        shutil.copytree(ROOT / 'web/dist', target / 'web-shell')
        shutil.copyfile(ROOT / 'web/package-lock.json', target / 'web-package-lock.json')
        # 保留类型文件间的相对引用，行业项目离线检查时无需读取平台源码。
        for name in ('industry', 'insights', 'reports', 'api'):
            shutil.copyfile(ROOT / f'web/src/types/{name}.ts', target / f'{name}.d.ts')
    migrations = {Path(k).name: hashlib.sha256(v).hexdigest() for k, v in jars['core-migrations'].items()}
    contents = {str(p.relative_to(target)): digest(p) for p in sorted(target.rglob('*')) if p.is_file()}
    lock = {'platform': VERSION, 'sdk_api': 1, 'contracts': {'http': 1}, 'files': contents,
            'schema_target': max(int(k.split('__')[0][1:]) for k in migrations), 'migrations': migrations}
    path = target / 'platform.lock.json'
    path.write_text(json.dumps(lock, ensure_ascii=False, indent=2, sort_keys=True) + '\n', encoding='utf-8')
    print('平台制品清单 SHA-256', digest(path))


def main():
    """只写入尚不存在的输出目录，防止覆盖既有发布组合。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=Path, default=ROOT / 'server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar')
    parser.add_argument('--out', type=Path, required=True)
    parser.add_argument('--with-web', action='store_true', help='附带本次构建的静态网页、前端锁和行业接口类型')
    args = parser.parse_args()
    package(args.jar.resolve(), args.out.resolve(), args.with_web)


if __name__ == '__main__':
    main()
