#!/usr/bin/env python3
"""行业工程独立编译入口。只读取本工程和已核对的二进制套件，运行时无需下载。"""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

KIT = Path(__file__).resolve().parent


def digest(path):
    """按文件字节校验，不依赖修改时间。"""
    return hashlib.sha256(path.read_bytes()).hexdigest()


def read(path):
    """所有工程清单统一使用 UTF-8。"""
    return json.loads(path.read_text(encoding='utf-8'))


def verify(root, expected):
    """禁止遗漏、替换或额外夹带依赖。"""
    files = {str(p.relative_to(root)): digest(p) for p in root.rglob('*') if p.is_file() and p != root / 'platform.lock.json'}
    if files != expected:
        raise ValueError('平台制品与清单不一致')


def compile_java(source, destination, dependencies):
    """明确指定类路径和空源路径，避免同目录的非公开实现参与编译。"""
    destination.mkdir()
    subprocess.run(['javac', '--release', '21', '-encoding', 'UTF-8', '-proc:none', '-sourcepath', str(destination),
                    '-classpath', os.pathsep.join(map(str, dependencies)), '-d', str(destination), str(source)], check=True)


def jar(path, folder, resources):
    """固定时间与顺序，保证同一工具链和输入可以重建。"""
    files = {str(p.relative_to(folder)): p.read_bytes() for p in folder.rglob('*.class')}
    with ZipFile(path, 'x') as target:
        for name, content in sorted({**files, **resources}.items()):
            target.writestr(ZipInfo(name), content, compress_type=ZIP_DEFLATED)


def assemble(project, output, expected, lock):
    """行业实现、契约测试和启动装配使用互相隔离的编译类路径。"""
    platform = KIT / 'platform.lock.json'
    if digest(platform) != expected:
        raise ValueError('未锁定本次平台制品')
    kit = read(platform)
    verify(KIT, kit['files'])
    spec = read(project / 'project.json')
    manifest = read(project / 'manifest.json')
    if any(spec[k] != kit[k] for k in ('platform', 'sdk_api')) or any(
            spec[k] != manifest[k] for k in ('key', 'version', 'sdk_api')):
        raise ValueError('项目、清单或平台世代不匹配')
    if not re.fullmatch('[a-z][a-z0-9-]*', spec['key']) or not re.fullmatch('[A-Za-z][A-Za-z0-9]*', spec['module']):
        raise ValueError('模块名称不合法')
    if not re.fullmatch(r'[a-zA-Z][a-zA-Z0-9_.]{0,180}', spec['entry']):
        raise ValueError('装配入口不合法')
    if output.exists():
        raise FileExistsError('请使用新的装配输出目录')
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as work:
        staged = Path(work) / 'candidate'
        staged.mkdir()
        build(project, staged, spec, expected, lock)
        staged.rename(output)
    print('已构建', spec['key'], output / 'application.jar')


def build(project, output, spec, expected, lock):
    """先在暂存目录生成和比对全部制品，验证失败时不保留可启动的半成品。"""
    lib = output / 'lib'
    shutil.copytree(KIT / 'lib', lib)
    shutil.copyfile(KIT / 'LICENSE', output / 'LICENSE')
    if (KIT / 'web-shell').is_dir():
        shutil.copytree(KIT / 'web-shell', output / 'web-shell')
    sdk = lib / 'sdk-api.jar'
    industry = lib / (spec['key'] + '.jar')
    with tempfile.TemporaryDirectory(dir=output) as work:
        root = Path(work)
        compile_java(project / (spec['module'] + '.java'), root / 'industry', [sdk])
        jar(industry, root / 'industry', {spec['key'] + '/manifest.json': (project / 'manifest.json').read_bytes()})
        tests = [sdk, industry, KIT / 'sdk-testkit.jar']
        compile_java(project / 'ContractTest.java', root / 'test', tests)
        subprocess.run(['java', '-cp', os.pathsep.join(map(str, [*tests, root / 'test'])),
                        spec['entry'].rsplit('.', 1)[0] + '.ContractTest'], check=True, timeout=30)
        compile_java(project / 'Application.java', root / 'entry', [sdk, industry, lib / 'platform-starter.jar'])
        # 清单续行按 ASCII 字节分段，类路径不包含测试工具或目录通配符。
        paths = ' '.join('lib/' + p.name for p in sorted(lib.glob('*.jar')))
        header = 'Manifest-Version: 1.0\r\n'
        for line in ['Main-Class: ' + spec['entry'], 'Class-Path: ' + paths]:
            header += '\r\n '.join(line[i:i + 68] for i in range(0, len(line), 68)) + '\r\n'
        jar(output / 'application.jar', root / 'entry', {'META-INF/MANIFEST.MF': (header + '\r\n').encode('ascii')})
    result = {'project': spec, 'platform_lock': expected, 'manifest': digest(project / 'manifest.json'),
              'files': {str(p.relative_to(output)): digest(p) for p in sorted(output.rglob('*')) if p.is_file()}}
    if lock and read(lock) != result:
        raise ValueError('新装配与指定的项目锁不同，禁止替换原项目')
    (output / 'assembly.lock.json').write_text(json.dumps(result, indent=2, sort_keys=True) + '\n', encoding='utf-8')


def main():
    """首次装配须提供已核对的平台锁摘要，复建时可额外指定原项目锁。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--project', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    parser.add_argument('--platform-sha256', required=True)
    parser.add_argument('--locked', type=Path)
    args = parser.parse_args()
    assemble(args.project.resolve(), args.out.resolve(), args.platform_sha256, args.locked)


if __name__ == '__main__':
    main()
