#!/usr/bin/env python3
"""复用隔离 PostgreSQL/API，构建真实 Web 并运行桌面及窄屏 Playwright 全链路。"""

import argparse
import contextlib
import datetime
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import time

from acceptance_scenario import HTTP
from backup_restore import write_json
from run_acceptance import ROOT, api, postgres, API_START_TIMEOUT_SECONDS, API_STOP_TIMEOUT_SECONDS, READINESS_POLL_SECONDS


@contextlib.contextmanager
def web_server(api_url, artifacts):
    """只启动本轮的生产预览及同源代理，不复用其他开发服务。"""
    with socket.socket() as listener:
        listener.bind(('127.0.0.1', 0))
        port = listener.getsockname()[1]
    environment = os.environ.copy()
    environment['CONTENT_AI_OPS_DEV_API_TARGET'] = api_url.removesuffix('/api/v1')
    web_url = f'http://127.0.0.1:{port}'
    with (artifacts / 'web.log').open('wb') as logfile:
        process = subprocess.Popen(['node', str(ROOT / 'web/node_modules/vite/bin/vite.js'), 'preview', str(ROOT / 'web'),
                                    '--host', '127.0.0.1', '--port', str(port), '--strictPort'],
                                   cwd=ROOT, env=environment, stdout=logfile, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + API_START_TIMEOUT_SECONDS
            while time.monotonic() < deadline:
                if process.poll() is not None:
                    raise RuntimeError('隔离 Web 启动失败，详见 web.log')
                try:
                    with HTTP.open(web_url, timeout=1) as response:
                        if response.status == 200:
                            break
                except OSError:
                    time.sleep(READINESS_POLL_SECONDS)
            else:
                raise RuntimeError('隔离 Web 启动超时')
            yield web_url
        finally:
            process.terminate()
            try:
                process.wait(timeout=API_STOP_TIMEOUT_SECONDS)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()


def validate_browser_report(path):
    """退出码不能替代有效验收；空执行、失败、跳过或自动重试都必须拒绝。"""
    data = json.loads(path.read_text(encoding='utf-8'))
    statistics = data['stats']
    if statistics['expected'] < 1 or any(statistics[key] for key in ('unexpected', 'skipped', 'flaky')):
        raise RuntimeError('浏览器报告必须有通过场景，且失败、跳过、重试均为零')
    return {key: statistics[key] for key in ('expected', 'unexpected', 'skipped', 'flaky')}


def main():
    """所有数据库与文件均在新环境中生成；无论测试结果如何都清理本轮服务并保留证据。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=Path, default=ROOT / 'server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar')
    parser.add_argument('--artifacts', type=Path, help='必须不存在的报告目录；默认使用系统临时目录')
    parser.add_argument('--project', choices=['desktop', 'narrow'], help='只复验指定视口；省略则两种视口均须通过')
    arguments = parser.parse_args()
    if not arguments.jar.is_file():
        parser.error('请先执行 mvn -f server/pom.xml -Pintegration verify 构建真实 API')
    previous_umask = os.umask(0o077)
    artifacts = arguments.artifacts.absolute() if arguments.artifacts else Path(tempfile.mkdtemp(prefix='content-ai-ops-browser-'))
    if arguments.artifacts:
        artifacts.mkdir(mode=0o700, parents=True, exist_ok=False)
    report = {'status': 'RUNNING', 'startedAt': datetime.datetime.now(datetime.timezone.utc).isoformat()}
    try:
        subprocess.run(['npm', 'run', 'build'], cwd=ROOT / 'web', check=True)
        with postgres('browser') as (database, database_port):
            storage = artifacts / 'files'
            storage.mkdir()
            with api(arguments.jar.absolute(), database_port, storage, artifacts / 'api.log') as api_url:
                with web_server(api_url, artifacts) as web_url:
                    fixture = artifacts / 'environment.json'
                    write_json(fixture, {'webUrl': web_url, 'artifacts': str(artifacts)})
                    environment = os.environ.copy()
                    environment['CONTENT_AI_OPS_BROWSER_FIXTURE'] = str(fixture)
                    command = ['npm', 'run', 'test:browser:run']
                    if arguments.project:
                        command += ['--', '--project', arguments.project]
                    result = subprocess.run(command, cwd=ROOT / 'web', env=environment)
                    if result.returncode:
                        raise RuntimeError('浏览器场景失败，详见 Playwright 报告、截图、轨迹及 requests.json 中的 trace_id')
                    report['browser'] = validate_browser_report(artifacts / 'playwright-report.json')
            # 浏览器关闭后保存独立计数；不在业务流程中通过 SQL 修改状态。
            report['tables'] = database.snapshot()['tables']
        report['status'] = 'PASSED'
        return 0
    except Exception as error:
        report.update(status='FAILED', error=str(error))
        print('浏览器验收失败：' + str(error), file=sys.stderr)
        return 1
    finally:
        report['finishedAt'] = datetime.datetime.now(datetime.timezone.utc).isoformat()
        write_json(artifacts / 'report.json', report)
        print('浏览器验收报告：' + str(artifacts / 'report.json'), flush=True)
        os.umask(previous_umask)


if __name__ == '__main__':
    sys.exit(main())
