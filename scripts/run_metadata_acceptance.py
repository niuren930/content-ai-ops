#!/usr/bin/env python3
"""在隔离实例验证人工登记和辅助整理，默认只使用本机规则，可显式选择同机已启动的模型。"""

import argparse
from pathlib import Path
import tempfile
import time
import uuid

from acceptance_scenario import Scenario
from run_acceptance import ROOT, api, postgres

# 纯合成原文，明确类型便于独立核对。模型只选原句，不接受另写摘要。
TEXT = '设备保养培训资料。设备保养前必须关闭电源，并在机身挂上检修标识。每月更换一次滤网，登记设备编号和更换日期。维护完成后检查滤网是否锁紧。'
# 使用两个已有的职责，制作人和许可核验人不共用身份。
AUTHOR = 'a_operator'
PUBLISHER = 'a_publisher'


def exercise(model, model_port):
    """用相同的合成资料验证未配置、专项许可、额度、明确采纳和同键重放。"""
    jar = ROOT / 'server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar'
    with tempfile.TemporaryDirectory(prefix='content-metadata-') as temp, postgres('advice') as (_, port):
        folder = Path(temp)
        files = folder / 'files'
        with api(jar, port, files, folder / 'default.log') as base:
            case = Scenario(base, {'assertions': 0, 'requests': [], 'stages': []})
            case.begin('关闭整理仍可手工填写版本摘要和登记许可')
            case.check(case.request('GET', '/health')['metadataMode'] == 'OFF', '实例应默认关闭模型和规则')
            root = case.workspace('a')
            job = case.upload('maintenance.txt', TEXT.encode())
            asset = case.asset_from_job(job, '设备保养培训')
            path = root + '/assets/' + asset + '/versions'
            source = case.source('INTERNAL')
            source['purposes'].append('AI_METADATA')
            content = {'title': '设备保养培训', 'summary': '原版手工登记', 'typeCode': 'document',
                       'tags': ['保养'], 'fileIds': [job['fileId']], 'sourceLicense': source}
            version = case.request('POST', path, AUTHOR, {'content': content}, 201, key=str(uuid.uuid4()))
            parent = version['id']
            reference = path + '/' + parent
            advice = reference + '/files/' + job['fileId'] + '/metadata-suggestions'
            case.request('POST', advice, AUTHOR, expected=503)
        with api(jar, port, files, folder / 'advice.log', metadata=(model, model_port)) as base:
            case.base_url = base
            case.begin('核对许可与索引，整理后人工选择和修改，不复制许可或审批')
            for actor in [AUTHOR, PUBLISHER, 'a_reviewer']:
                case.login(actor)
            case.request('POST', advice, AUTHOR, expected=409)
            case.request('POST', reference + '/license', PUBLISHER,
                         {'lockVersion': 0, 'decision': 'VERIFIED', 'reason': '核验合成资料的本机整理许可'})
            case.request('POST', advice, 'a_reviewer', expected=403)
            deadline = time.monotonic() + 30
            while not case.request('POST', root + '/library/text-search', AUTHOR, {'keyword': '滤网'})['hits']['items']:
                if time.monotonic() > deadline:
                    raise TimeoutError('合成原件未完成正文提取')
                time.sleep(0.3)
            result = case.request('POST', advice, AUTHOR)
            case.check(result['engine'] == ('MODEL' if model else 'RULES') and result['versionId'] == parent
                       and result['fileId'] == job['fileId'], '不能伪造引擎或其他附件来源')
            candidate = result['advice']
            evidence = candidate['evidence'][0]
            offset = evidence['start'] - 1
            case.check(TEXT[offset:offset + evidence['length']] == candidate['summary'] and offset > 0,
                       '摘要须能回到原句，不能使用仅含标题的第一句')
            case.check(candidate['tags'] and all(tag in TEXT for tag in candidate['tags']), '标签须来自原文')
            case.check(candidate['typeCode'] == 'training', '本次来源明确为培训资料')
            case.request('POST', advice, AUTHOR, expected=429)
            manual = '维护前断电，维护后检查滤网。'
            edited = dict(content, summary=manual, suggestionId=result['id'], tags=candidate['tags'][:1], sourceLicense={})
            body = {'content': edited, 'previousVersionId': parent}
            key = str(uuid.uuid4())
            draft = case.request('POST', path, AUTHOR, body, 201, key=key)
            case.check(draft['status'] == 'DRAFT' and draft['licenseStatus'] == 'UNKNOWN' and draft['content']['summary'] == manual
                       and draft['content']['typeCode'] == 'document' and draft['content']['suggestionId'] == result['id'],
                       '只保存人工确认内容，新稿许可须重新核验')
            case.check(case.request('POST', path, AUTHOR, body, 201, key=key)['id'] == draft['id'], '重放不能产生新稿')
            case.request('POST', path, AUTHOR, body, 409, key=str(uuid.uuid4()))
            case.check(case.request('GET', reference, AUTHOR)['content']['summary'] == '原版手工登记', '旧版本不得被覆盖')
            print('整理验收通过，模式', result['engine'], '，共', case.report['assertions'], '项断言。')


def main():
    """不接受外部地址，不安装模型，不使用现有业务环境。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--model', default='', help='已在本机提供结构化输出的模型名，留空使用规则')
    parser.add_argument('--port', type=int, help='仅在指定模型时传入本机回环端口')
    options = parser.parse_args()
    if bool(options.model) != (options.port is not None) or (options.port is not None and not 1 <= options.port <= 65535):
        parser.error('模型名和有效本机端口须同时指定')
    exercise(options.model, options.port)


if __name__ == '__main__':
    main()
