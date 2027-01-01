#!/usr/bin/env python3
"""用合成资料验证正式版引文、无依据、跨空间拒绝、撤回与可选的本机模型选段。"""

import argparse
from pathlib import Path
import tempfile
import time

from acceptance_scenario import Scenario
from run_acceptance import ROOT, api, postgres

# 只用合成的设备资料，模型输入不包含真实用户信息。
TEXT = '设备保养操作规程。更换滤网前必须先关闭设备电源，并悬挂检修标识。每月检查一次滤网。'
QUESTION = '设备更换滤网前需要做哪些准备？'


class AnswerScenario(Scenario):
    """问答专项许可与辅助整理许可分别选择，两个用途不能互相替代。"""

    def source(self, purpose='EXTERNAL', until=90):
        """在合成的权利证据中额外声明问答用途。"""
        source = super().source(purpose, until)
        source['purposes'].append('AI_QA')
        return source

    def ask(self, question=QUESTION, model=False, actor='a_operator', expected=200, source=None):
        """每次都以当前会话重新读取授权和最新版本。"""
        body = {'question': question, 'useModel': model}
        if source is not None:
            body['source'] = source
        return self.request('POST', self.ws['a'] + '/library/answers', actor, body, expected=expected)

    def run_answers(self, model):
        """先以待审核版本验证拒绝，再发布并核对文字，最后撤回相同版本。"""
        root = self.workspace('a')
        self.workspace('b')
        job = self.upload('operations.txt', TEXT.encode())
        asset = self.asset_from_job(job, '设备操作手册')
        self.version(asset, job['fileId'], '待审核版本', publish=False)
        self.check(not self.ask()['citations'], '草稿不可参与问答')
        version = self.version(asset, job['fileId'], '设备操作手册', purpose='INTERNAL', until=5)
        deadline = time.monotonic() + 30
        while True:
            response = self.ask()
            if response['citations']:
                break
            if time.monotonic() > deadline:
                raise TimeoutError('正式版正文未能命中')
            time.sleep(0.4)
        self.check(response['mode'] == 'MATCH' and len(response['citations']) == 1, '未选择模型时只显示原文')
        hit = response['citations'][0]
        self.check(hit['quote'] == TEXT and hit['start'] == 1 and hit['fileId'] == job['fileId']
                   and hit['versionId'] == version['id'] and hit['versionNumber'] == 2 and hit['modelAllowed'],
                   '引文必须精确指向已核验的第二版原件')
        self.ask(actor='b_operator', expected=403)
        self.ask(actor='a_consumer', expected=403)
        self.check(not self.ask(actor='a_producer')['citations'], '非本人制作的资料不能通过问答读取')
        self.check(self.ask('本学期数学教材是什么版本？', True)['mode'] == 'NO_ANSWER', '无证据时不生成答案')
        for question in ('设备滤网是什么颜色？', 'ABC-01 设备更换滤网前需要做哪些准备？'):
            absent = self.ask(question, True)
            self.check(absent['mode'] == 'NO_ANSWER' and not absent['citations'], '缺失属性或型号不能误判为有依据')
        source = {key: hit[key] for key in ('assetId', 'versionId', 'fileId', 'revision')}
        follow = '每月检查什么？'
        self.check(self.ask(follow, source=source)['citations'] == [hit], '追问只在用户选中的原件中重新查找')
        self.ask(follow, source=source, actor='b_operator', expected=403)
        self.check(not self.ask(follow, source=source, actor='a_producer')['citations'], '来源标识不能代替访问授权')
        wrong = dict(source, revision=source['revision'] + 1)
        self.check(not self.ask(follow, source=wrong, model=True)['citations'], '修订不同不能扩大范围或调用模型')
        selected = self.ask(model=True, source=source)
        self.check(selected['mode'] == ('MODEL' if model else 'FALLBACK') and selected['citations'][0] == hit,
                   '模型选段或无模型回退都只能交付已核验的原文')
        if model:
            self.check(self.ask(model=True)['mode'] == 'QUOTA', '额度用尽仍可查询已授权的原文')
        self.check(not self.request('GET', root + '/inbox?filter=EXPIRING_SOON', 'a_publisher')['items'],
                   '五天后才到期的正式版不能出现在四十八小时范围内')
        expiring = self.request('GET', root + '/inbox?filter=EXPIRING', 'a_publisher')['items']
        self.check([item['detailId'] for item in expiring] == [version['id']], '到期查询应只返回当前版')
        path = root + '/assets/' + asset + '/versions/' + version['id']
        self.request('POST', path + '/withdraw', 'a_publisher', {'lockVersion': version['lockVersion'], 'reason': '停用合成手册'})
        self.check(not self.ask(model=True)['citations'], '已撤回原文不能被重放')
        self.check(not self.request('GET', root + '/inbox?filter=EXPIRING', 'a_publisher')['items'], '撤回后不再提示到期')
        self.check(not self.ask(follow, source=source)['citations'], '已撤回来源不能继续追问')
        replacement = self.version(asset, job['fileId'], '设备操作手册第三版', purpose='INTERNAL', until=5)
        self.check(self.ask(follow)['citations'][0]['versionId'] == replacement['id'], '同一原件换版后，新查询使用当前版本')
        self.check(not self.ask(follow, source=source)['citations'], '旧坐标不得自动指向同原件的新版本')
        self.request('POST', root + '/assets/' + asset + '/versions/' + replacement['id'] + '/withdraw',
                     'a_publisher', {'lockVersion': replacement['lockVersion'], 'reason': '停止使用第三版'})
        self.check(not self.request('GET', root + '/inbox?filter=EXPIRING', 'a_publisher')['items'], '撤回后不再提示到期')


def main():
    """默认不启用模型，仅允许显式指定本机已启动的聊天补全端口。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--model', default='', help='本机模型名，省略时验证无模型路径')
    parser.add_argument('--port', type=int, help='本机回环端口，须和模型名一起提供')
    args = parser.parse_args()
    if bool(args.model) != (args.port is not None) or (args.port is not None and not 1 <= args.port <= 65535):
        parser.error('模型名和有效本机端口须同时指定')
    jar = ROOT / 'server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar'
    with tempfile.TemporaryDirectory(prefix='content-answer-') as temp, postgres('answers') as (_, port):
        folder = Path(temp)
        metadata = (args.model, args.port) if args.model else None
        with api(jar, port, folder / 'files', folder / 'api.log', metadata=metadata) as base:
            case = AnswerScenario(base, {'assertions': 0, 'requests': [], 'stages': []})
            case.run_answers(args.model)
            print('问答专项验收通过，共', case.report['assertions'], '项断言。')


if __name__ == '__main__':
    main()
