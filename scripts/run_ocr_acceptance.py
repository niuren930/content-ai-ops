#!/usr/bin/env python3
"""在一次性数据库中验证本机中英文 OCR、旧扫描件补建、页码与关闭后的权限。"""

import argparse
from pathlib import Path
import tempfile
import time

from acceptance_scenario import Scenario
from run_acceptance import ROOT, api, postgres

# 样本是同一份合成设备操作卡，扫描 PDF 第一页故意留空，检查页码不能压缩。
SAMPLES = {'jpg': ('image/jpeg', 1), 'png': ('image/png', 1), 'pdf': ('application/pdf', 2)}
# 真实识别和扫描轮询的总等待上限，单位秒。
INDEX_TIMEOUT = 120


def query(case, keyword, actor='a_operator', current=False):
    """始终通过原有正文接口发起查询，不直接读取索引表。"""
    return case.request('POST', case.ws['a'] + '/library/text-search', actor,
                        {'keyword': keyword, 'currentOnly': current})


def ask_manual(case, actor='a_operator'):
    """核对正式版选段也执行与正文搜索相同的识别开关与文件权限。"""
    return case.request('POST', case.ws['a'] + '/library/answers', actor,
                        {'question': 'ABC-2026 更换滤网'})['citations']


def wait_for_index(case):
    """等待后台提取完成，超过期限必须明确失败。"""
    deadline = time.monotonic() + INDEX_TIMEOUT
    while time.monotonic() < deadline:
        result = query(case, '更换滤网')
        if not result['coverage']['pending']:
            return result
        time.sleep(1)
    raise TimeoutError('正文提取未在等待上限内完成')


def exercise(executable):
    """同一批合成原件依次用默认、启用、再关闭 OCR 的打包服务验证。"""
    jar = ROOT / 'server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar'
    fixtures = ROOT / 'scripts/tests/fixtures'
    with tempfile.TemporaryDirectory(prefix='content-ocr-') as temp, postgres('ocr') as (_, port):
        directory = Path(temp)
        files = directory / 'files'
        with api(jar, port, files, directory / 'default.log') as base:
            case = Scenario(base, {'assertions': 0, 'requests': [], 'stages': []})
            case.begin('关闭识别时登记三份样本并确认 PDF 无文字层')
            case.workspace('a')
            for ext, (mime, _) in SAMPLES.items():
                source = fixtures / ('maintenance.' + ext)
                job = case.upload(source.name, source.read_bytes(), mime=mime)
                asset = case.asset_from_job(job, '设备操作卡 ' + ext)
                if ext == 'pdf':
                    manual = (asset, job['fileId'])
            result = wait_for_index(case)
            case.check(not result['ocrEnabled'] and not result['hits']['items'] and result['coverage']['empty'] == 1,
                       '未开启时不能检索扫描件或调度图片')
        with api(jar, port, files, directory / 'enabled.log', ocr_executable=executable) as base:
            case.begin('开启识别后补建索引并核对授权和原始页码')
            case.base_url = base
            case.login('a_operator')
            case.login('a_producer')
            result = wait_for_index(case)
            case.check(result['ocrEnabled'] and result['coverage']['searchable'] == 3, '三份原件必须全部完成识别')
            for phrase in ['更换滤网', 'ABC-2026']:
                hits = query(case, phrase)['hits']['items']
                case.check(len(hits) == 3 and {item['file']['mimeType'] for item in hits} == {v[0] for v in SAMPLES.values()},
                           '三种格式都应命中相同中文和型号')
                for hit in hits:
                    ext = Path(hit['file']['originalName']).suffix[1:]
                    case.check(hit['ocrPage'] == SAMPLES[ext][1] and 0 <= hit['ocrConfidence'] <= 100,
                               '页码或置信度异常')
            for result in [query(case, '滤网', 'a_producer'), query(case, '滤网', current=True)]:
                case.check(not result['hits']['items'] and not result['coverage']['searchable'], '范围外的图片不可见')
            case.check(not ask_manual(case), '未发布的识别正文不能参与问答')
            case.login('a_reviewer')
            case.login('a_publisher')
            version = case.version(*manual, '扫描操作卡')
            quotes = ask_manual(case)
            case.check(len(quotes) == 1 and quotes[0]['versionId'] == version['id'] and quotes[0]['ocrPage'] == 2
                       and 0 <= quotes[0]['ocrConfidence'] <= 100 and '更换滤网' in quotes[0]['quote'],
                       '扫描手册的问答须引用实际第二页并提供识别分数')
            case.check(not ask_manual(case, 'a_producer'), '未获授权的制作人不能通过问答读取识别内容')
        with api(jar, port, files, directory / 'disabled.log') as base:
            case.begin('关闭识别后再次登录，历史 OCR 结果不可检索')
            case.base_url = base
            case.login('a_operator')
            result = query(case, '滤网')
            case.check(not result['ocrEnabled'] and not result['hits']['items'] and not result['coverage']['searchable'],
                       '关闭后不得继续展示识别结果')
            case.check(not ask_manual(case), '关闭识别后问答也必须隐藏旧文字')
        print('本地 OCR 验收通过，共', case.report['assertions'], '项断言。')


def main():
    """只允许显式选择已安装的本地工具，不能传入外部服务或业务库连接。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--tesseract', type=Path, default=Path('/usr/bin/tesseract'), help='已安装中英文语言包的本机引擎路径')
    args = parser.parse_args()
    if not args.tesseract.is_file():
        parser.error('请安装 Tesseract 及 chi_sim、eng 语言包，或指定 --tesseract')
    exercise(args.tesseract.resolve())


if __name__ == '__main__':
    main()
