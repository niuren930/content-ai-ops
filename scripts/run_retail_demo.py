#!/usr/bin/env python3
"""用独立数据库、临时文件卷和真实 API 演示门店改价，不向已有空间写入示例。"""

import argparse
import json
from pathlib import Path
import secrets
import subprocess
import tempfile
import time
import uuid

from acceptance_scenario import Scenario
from run_acceptance import ROOT, api, postgres
from run_browser_acceptance import web_server

# 东街店两人、西街店一人，演示单位内一人完成与全员完成的差异。
TEAM = {
    'admin': ('总部管理员', 'OWNER'), 'operator': ('区域督导', 'OPERATOR'),
    'reviewer': ('品牌审核专员', 'REVIEWER'), 'publisher': ('活动发布专员', 'PUBLISHER'),
    'east': ('东街店店长', 'CONSUMER'), 'east_staff': ('东街店店员', 'CONSUMER'),
    'west': ('西街店店长', 'CONSUMER'),
}
# 示例资料仅面向虚构的直营门店。
AUDIENCE = '直营店'


class RetailDemo(Scenario):
    """复用本地验收客户端，逐项操作真实内容，保留审核和撤回证据。"""

    def initialize(self, password):
        """本次运行独立生成登录密码，按职责显式分配角色和领取范围。"""
        for account, (display, role) in TEAM.items():
            credentials = {'username': 'demo_' + account, 'password': password}
            self.request('POST', '/auth/register', body={**credentials, 'displayName': display}, expected=201)
            login = self.request('POST', '/auth/login', body=credentials)
            self.accounts[account] = {'token': login['token'], 'userId': login['user']['id']}
            if role == 'OWNER':
                space = self.request('POST', '/workspaces', account, {
                    'name': '春日百货 · 门店换版演示', 'templateCode': 'RETAIL', 'timezone': 'Asia/Shanghai',
                }, 201)
                self.root = '/workspaces/' + space['id']
                continue
            member = self.request('POST', self.root + '/members', 'admin', {
                # 督导在演示中兼任成员管理员，才能核对未领齐名单，单独的发布账号仅能看汇总。
                'username': credentials['username'], 'roles': [role, 'ADMIN'] if role == 'OPERATOR' else [role],
            }, 201)
            if role == 'CONSUMER':
                updated = self.request('PUT', self.root + '/members/' + member['userId'] + '/audiences', 'admin', {
                    'audienceGroups': [AUDIENCE], 'lockVersion': member['lockVersion'],
                })
                self.accounts[account]['lockVersion'] = updated['lockVersion']
        self.stores = {}
        for name, accounts in [('东街店', ['east', 'east_staff']), ('西街店', ['west'])]:
            store = self.request('POST', self.root + '/units', 'admin', {'name': name}, 201)
            self.stores[name] = store
            members = [{'userId': self.accounts[key]['userId'], 'lockVersion': self.accounts[key]['lockVersion']} for key in accounts]
            self.request('POST', self.root + '/units/' + store['id'] + '/members', 'admin', {
                'lockVersion': store['lockVersion'], 'assign': True, 'members': members,
            })
        # 上传验收客户端使用账号首字母查找本轮空间。
        self.ws['o'] = self.root
        plan = self.create('/plans', 'operator', {
            'title': '周末会员日', 'purpose': 'INTERNAL', 'audience': AUDIENCE, 'channel': 'LOCAL', 'region': 'CN',
            'timezone': 'Asia/Shanghai', 'useFrom': self.date(8), 'useUntil': self.date(15), 'preparationDeadline': self.date(1),
        })
        self.plan = '/plans/' + plan['id']
        self.request('POST', self.root + self.plan + '/requirements', 'operator', {
            'stableKey': 'weekend-display', 'matchFields': {'活动编号': 'WEEKEND-01'}, 'title': '收银台陈列指引', 'typeCode': 'guide', 'quantity': 1,
            'required': True, 'deadlineAt': self.date(1), 'acceptanceItems': ['CONTENT_CORRECT', 'FORMAT_READABLE'],
            'changeReason': '首次准备活动指引',
        }, 201)
        self.transition(self.plan, 'activate', 'operator', self.request('GET', self.root + self.plan, 'operator'))
        return plan['id']

    def create(self, path, account, body):
        """每次新建对象使用独立幂等键，沿用真实 HTTP 响应码。"""
        return self.request('POST', self.root + path, account, body, 201, key=str(uuid.uuid4()))

    def transition(self, path, action, account, current, **fields):
        """仅使用前一步返回的锁版本推进状态，冲突立即停止。"""
        return self.request('POST', self.root + path + '/' + action, account, {
            'lockVersion': current['lockVersion'], **fields,
        })

    def prepare(self, number, price, previous=None, pending=False):
        """逐版上传独立文本，第三版停在送审状态，留给用户试用。"""
        text = f'春日百货 · 周末会员日（演示）\n收银台陈列指引 v{number}\n保温杯会员价 {price} 元。请更换收银台价签。'
        if pending:
            text += '请在开店前核对货架与收银台价格一致。'
        job = self.upload(f'weekend-v{number}.txt', text.encode(), 'operator')
        if previous is None:
            self.asset = self.asset_from_job(job, '会员日收银台陈列指引', 'operator')
        else:
            self.request('POST', self.root + '/upload-jobs/' + job['id'] + '/confirm', 'operator', {
                'action': 'LINK_EXISTING', 'assetId': self.asset,
            })
        self.versions = '/assets/' + self.asset + '/versions/'
        source = {**self.source('INTERNAL'), 'audiences': [AUDIENCE], 'author': '春日百货品牌组'}
        version = self.create(self.versions.rstrip('/'), 'operator', {
            'previousVersionId': previous, 'content': {
                'title': f'会员日陈列指引 v{number} · {price} 元', 'typeCode': 'guide', 'tags': ['会员日', '收银台'],
                'fileIds': [job['fileId']], 'sourceLicense': source, 'businessFields': {'活动编号': 'WEEKEND-01'},
            },
        })
        path = self.versions + version['id']
        version = self.transition(path, 'submit', 'operator', version, reviewerId=self.accounts['reviewer']['userId'])
        if pending:
            return version
        version = self.transition(path, 'review', 'reviewer', version, approved=True, reason='逐项检查演示稿',
                                  checks={'CONTENT_CORRECT': True, 'FORMAT_READABLE': True, 'PURPOSE_MATCH': True})
        version = self.transition(path, 'license', 'publisher', version, decision='VERIFIED', reason='自制演示材料')
        return self.transition(path, 'publish', 'publisher', version, scope={
            'purpose': 'INTERNAL', 'audience': AUDIENCE, 'channel': 'LOCAL', 'region': 'CN',
            'from': self.date(0), 'until': self.date(30),
        })

    def distribute(self, plan_id, version, additional=()):
        """锁定指定版本，人工回执只使用合成证据和保留域名，不投放外部渠道。"""
        release = self.create('/releases', 'operator', {
            'title': version['content']['title'], 'planId': plan_id,
            'items': [{'assetId': self.asset, 'versionId': version['id']}, *additional], 'openFrom': self.date(-0.01),
            'openUntil': self.date(15), 'timezone': 'Asia/Shanghai', 'note': '演示门店换版',
        })
        path = '/releases/' + release['id']
        release = self.transition(path, 'lock', 'publisher', release)
        item = release['items'][0]['id']
        for row in release['items']:
            self.create(path + '/receipts', 'publisher', {
                'releaseItemId': row['id'], 'targetIdentity': '直营店公告栏', 'entryUrl': 'https://example.invalid/store',
                'evidence': '演示公告栏已核对', 'status': 'VERIFIED', 'note': '仅为合成回执',
            })
        self.transition(path, 'open', 'publisher', release)
        return path, self.create(path + '/items/' + item + '/claims', 'east', None)

    def check_text_search(self):
        """用打包的服务解析真实文字层 PDF，并检查失效旧价、待审稿与受众读取边界。"""
        stream = b'BT /F1 14 Tf 72 700 Td (Handbook ABC-001) Tj ET'
        objects = [b'<< /Type /Catalog /Pages 2 0 R >>', b'<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
                   b'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>',
                   b'<< /Length %d >>\nstream\n%s\nendstream' % (len(stream), stream), b'<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>']
        pdf = bytearray(b'%PDF-1.4\n')
        offsets = []
        for index, data in enumerate(objects, 1):
            offsets.append(len(pdf))
            pdf.extend(b'%d 0 obj\n%s\nendobj\n' % (index, data))
        start = len(pdf)
        pdf.extend(b'xref\n0 6\n0000000000 65535 f \n')
        for position in offsets:
            pdf.extend(b'%010d 00000 n \n' % position)
        pdf.extend(b'trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n%d\n' % start + b'%%EOF\n')
        job = self.upload('handbook.pdf', bytes(pdf), 'operator', mime='application/pdf')
        asset = self.asset_from_job(job, '演示说明书', 'operator')
        path = self.root + '/library/text-search'
        deadline = time.monotonic() + 40
        while True:
            result = self.request('POST', path, 'operator', {'keyword': 'abc-001'})
            rows = result['hits']['items']
            if rows or time.monotonic() >= deadline:
                break
            time.sleep(0.5)
        self.check(len(rows) == 1 and rows[0]['matched'] == 'ABC-001' and rows[0]['file']['assetId'] == asset,
                   '打包应用须从合成 PDF 文字层匹配原始大小写')
        self.check(not self.request('POST', path, 'operator', {'keyword': '129 元'})['hits']['items'], '撤回的旧价不可通过正文检索发现')
        answer = self.request('POST', self.root + '/library/answers', 'operator', {'question': '保温杯会员价是多少？'})
        quotes = answer['citations']
        self.check(answer['mode'] == 'MATCH' and len(quotes) == 1 and quotes[0]['versionId'] == self.current_version
                   and '99 元' in quotes[0]['quote'] and '开店前' not in quotes[0]['quote'], '只应引用正式版 99 元，排除旧价与待审稿')
        hits = self.request('POST', path, 'reviewer', {'keyword': '开店前'})['hits']['items']
        self.check(len(hits) == 1 and hits[0]['file']['assetId'] == self.asset, '受派审核人应可查阅第三版的正文')
        self.request('POST', path, 'west', {'keyword': '开店前'}, expected=403)
        latest = self.request('POST', path, 'operator', {'keyword': '收银台价签', 'currentOnly': True})
        official = latest['hits']['items']
        self.check(len(official) == 1 and official[0]['currentVersion'] == 2 and official[0]['file']['originalName'] == 'weekend-v2.txt'
                   and latest['coverage']['searchable'] == 1, '只看当前正式版时必须排除第三版和其他未发布附件')

    def check_inbox(self):
        """在多角色会话验证每类提醒、读取边界、按人已读、撤回和新版本定位。"""
        root = self.root + '/inbox'
        def notices(actor, query=''):
            """读取本人消息列表，返回已按紧急程度排序的当前状态。"""
            return self.request('GET', root + query, actor)['items']
        self.check(not notices('admin'), '纯管理身份不应看见业务待办')
        self.check([item['kind'] for item in notices('operator')] == ['FEEDBACK_HANDLE'], '督导只需跟进反馈')
        self.check([item['kind'] for item in notices('publisher')] == ['RELEASE_DISPOSE'], '旧清单有外部副本待处置')
        review = notices('reviewer')[0]
        self.check(review['kind'] == 'VERSION_REVIEW' and review['targetId'] == self.asset, '受派审核应定位到目标资产')
        version = self.request('GET', self.root + self.versions + review['detailId'], 'reviewer')
        self.check(version['status'] == 'IN_REVIEW' and version['number'] == 3, '提醒必须打开第三版，不能回落到正式版')
        self.request('GET', self.root + self.versions + review['detailId'], 'west', expected=403)
        self.check([item['kind'] for item in notices('east', '?filter=URGENT')] == ['CLAIM_WITHDRAWN'], '已领取旧版须收到撤回提示')
        west = notices('west')
        self.check(len(west) == 1 and west[0]['kind'] == 'CLAIM_COLLECT' and not west[0]['read'], '西街店待领新版')
        for _ in range(2):
            self.request('POST', root + '/read', 'west', {'keys': [west[0]['key'], review['key']]})
        self.check(self.request('GET', root + '/unread', 'west') == 0 and not notices('west', '?filter=UNREAD'), '重复标记只修改本人未读')
        self.check(notices('west')[0]['read'] and not notices('east_staff')[0]['read'], '已读不等于完成，两名受众互不影响')
        self.check(not notices('reviewer')[0]['read'], '不能修改其他身份的已读状态')

    def check_split_package(self):
        """仅在自动验收中再开放两项清单，防止把两人各领一项算作门店领齐。"""
        original = {'assetId': self.asset, 'versionId': self.current_version}
        extra = self.prepare(4, 89)
        path, first = self.distribute(self.plan.split('/')[-1], extra, [original])
        release = self.request('GET', self.root + path, 'operator')
        other = next(item['id'] for item in release['items'] if item['id'] != first['releaseItemId'])
        endpoint = path + '/items/' + other + '/claims'
        second = self.create(endpoint, 'east_staff', None)
        for actor, claim in [('east', first), ('east_staff', second)]:
            self.request('POST', self.root + '/claims/' + claim['id'] + '/confirm-use', actor, {'note': '核对单项'})
        report = self.root + '/claims/unit-targets?releaseId=' + release['id']
        counts = self.request('GET', report, 'operator')['counts']
        self.check(counts['expected'] == 1 and counts['complete'] == counts['confirmed'] == 0,
                   '东街店两人各自确认一项时不能拼接为领齐或确认整包')
        remaining = self.create(endpoint, 'east', None)
        counts = self.request('GET', report, 'operator')['counts']
        self.check(counts['complete'] == 1 and counts['confirmed'] == counts['allComplete'] == 0,
                   '店长领齐但尚未确认时须与全员领齐分开')
        self.request('POST', self.root + '/claims/' + remaining['id'] + '/confirm-use', 'east', {'note': '核对整包'})
        counts = self.request('GET', report, 'operator')['counts']
        self.check(counts['confirmed'] == 1 and counts['allConfirmed'] == 0, '代表确认不能代替全员确认')
        self.request('POST', self.root + '/units/' + self.stores['东街店']['id'] + '/members', 'admin', {
            'lockVersion': 0, 'assign': False, 'members': [{'userId': self.accounts['east_staff']['userId'],
              'lockVersion': self.request('GET', self.root + '/members/me', 'east_staff')['lockVersion']}],
        })
        next_path, _ = self.distribute(self.plan.split('/')[-1], extra)
        next_report = self.request('GET', self.root + '/claims/unit-targets?releaseId=' + next_path.split('/')[-1], 'operator')
        self.check(next_report['counts']['unassigned'] == 1 and next_report['counts']['expected'] == 1
                   and next_report['counts']['allComplete'] == 1, '未分配成员单独统计，不并入门店分母')
        self.check(self.request('GET', report, 'operator')['counts'] == counts, '移出单位不得重算历史整包进度')

    def check_membership_change(self):
        """移出受众后名单保留历史，目录和实际领取则立即复核实时资格。"""
        entry = self.request('GET', self.root + '/claim-catalog', 'west')['items'][0]
        member = self.request('GET', self.root + '/members/me', 'west')
        self.request('PUT', self.root + '/members/' + member['userId'] + '/audiences', 'admin', {
            'audienceGroups': [], 'lockVersion': member['lockVersion'],
        })
        self.check(not self.request('GET', self.root + '/claim-catalog', 'west')['items'], '移组后不能看到新目录')
        self.check(not self.request('GET', self.root + '/inbox', 'west')['items'], '移组后不能看到已读的待领标题')
        claim_path = self.root + '/releases/' + entry['releaseId'] + '/items/' + entry['items'][0]['id'] + '/claims'
        self.request('POST', claim_path, 'west', key=str(uuid.uuid4()), expected=403)
        progress = self.request('GET', self.root + '/claims/targets?releaseId=' + entry['releaseId'], 'operator')
        self.check(progress['expected'] == 3 and member['userId'] in [item['userId'] for item in progress['missing']['items']],
                   '移组不能改变原分母和未领齐记录')
        # 调店和改名后保留原清单归属，不得靠单位获得已被撤销的受众资格。
        for name, assign in [('西街店', False), ('东街店', True)]:
            store = self.stores[name]
            current = self.request('GET', self.root + '/members/me', 'west')
            self.request('POST', self.root + '/units/' + store['id'] + '/members', 'admin', {
                'lockVersion': store['lockVersion'], 'assign': assign,
                'members': [{'userId': current['userId'], 'lockVersion': current['lockVersion']}],
            })
        self.request('PUT', self.root + '/units/' + self.stores['西街店']['id'], 'admin', {
            'name': '原西街店', 'enabled': False, 'lockVersion': self.stores['西街店']['lockVersion'],
        })
        self.request('POST', claim_path, 'west', key=str(uuid.uuid4()), expected=403)
        self.check_stores(entry['releaseId'])

    def check_stores(self, release_id):
        """同一成员领齐才算代表门店完成，全员口径、未分配和授权范围分别核对。"""
        path = self.root + '/claims/unit-targets?releaseId=' + release_id
        report = self.request('GET', path + '&size=1', 'operator')
        stats = report['counts']
        self.check([stats[key] for key in ('expected', 'complete', 'confirmed', 'allComplete', 'allConfirmed', 'unassigned')]
                   == [2, 1, 1, 0, 0, 0], '两家门店中仅东街店有代表完成，尚无门店全员完成')
        none = self.request('GET', path + '&filter=NO_RECIPIENT', 'operator')
        incomplete = self.request('GET', path + '&filter=INCOMPLETE', 'operator')
        self.check(none['counts'] == incomplete['counts'] == stats, '筛选单位明细不能改变冻结分母')
        self.check([item['name'] for item in none['units']['items']] == ['西街店'], '代表口径只剩西街店')
        self.check({item['name'] for item in incomplete['units']['items']} == {'西街店', '东街店'}, '全员口径两店均未完成')
        for scope, expected in [('NO_CONFIRMATION', {'西街店'}), ('NOT_ALL_CONFIRMED', {'西街店', '东街店'})]:
            filtered = self.request('GET', path + '&filter=' + scope, 'operator')
            self.check(filtered['counts'] == stats and {row['name'] for row in filtered['units']['items']} == expected,
                       '确认使用按同一人整包完成计算，追问只改变明细范围')
            restricted = self.request('GET', path + '&filter=' + scope, 'publisher')
            self.check(restricted['counts'] == stats and not restricted.get('units'), '追问不能取得原本不可见的单位名称')
        west = report['units']['items'][0]
        self.check(report['units']['hasMore'] and west['name'] == '西街店' and west['expected'] == 1 and not west['complete'],
                   '优先显示无人领齐的西街店，调店后也不改变历史单位名称')
        second = self.request('GET', path + '&size=1&page=1', 'operator')['units']
        east = second['items'][0]
        self.check(not second['hasMore'] and east['name'] == '东街店' and east['expected'] == 2 and east['confirmed'] == 1,
                   '东街店两人，仅店长确认使用')
        summary = self.request('GET', path, 'publisher')
        self.check(summary['counts'] == stats and not summary.get('units'), '无成员管理权只能读取汇总')
        self.request('GET', path, 'west', expected=403)

    def seed(self, password):
        """东街店反馈旧价，发布人撤回旧版并发放新版，西街店保留未领取状态。"""
        plan_id = self.initialize(password)
        first = self.prepare(1, 129)
        old_path, old_claim = self.distribute(plan_id, first)
        old_file = self.root + '/claims/' + old_claim['id'] + '/files/' + first['content']['fileIds'][0] + '/content'
        self.check('129 元' in self.request('GET', old_file, 'east', binary=True).decode(), '旧版下载内容不符')
        self.create('/feedback', 'east', {
            'assetId': self.asset, 'versionId': first['id'], 'releaseId': old_claim['releaseId'], 'claimId': old_claim['id'],
            'scenario': '东街店更换价签', 'content': '收银台指引写了 129 元，最新通知是 99 元，请确认。',
        })
        self.transition(self.versions + first['id'], 'withdraw', 'publisher', first, reason='改为 99 元，请停用旧版价签')
        self.request('GET', old_file, 'east', expected=403)
        old = self.request('GET', self.root + old_path, 'publisher')
        self.check(old['status'] == 'INVALIDATED' and old['dispositions'][0]['status'] == 'PENDING_DISPOSITION', '旧版需跟进公告栏')
        second = self.prepare(2, 99, first['id'])
        self.current_version = second['id']
        current_path, claim = self.distribute(plan_id, second)
        self.request('POST', self.root + '/claims/' + claim['id'] + '/confirm-use', 'east', {'note': '已更换价签'})
        report_url = self.root + '/claims/targets?releaseId=' + claim['releaseId']
        progress = self.request('GET', report_url, 'operator')
        self.check((progress['expected'], progress['complete'], progress['confirmed']) == (3, 1, 1), '三人应领，东街店店长已完成')
        historical = self.request('GET', self.root + '/claims/targets?releaseId=' + old_claim['releaseId'], 'operator')
        self.check((historical['expected'], historical['complete'], historical['confirmed']) == (3, 1, 0), '旧清单应保留历史领取事实')
        self.check({row['userId'] for row in progress['missing']['items']} == {self.accounts[key]['userId'] for key in ['west', 'east_staff']},
                   '西街店店长和东街店店员待领取')
        self.check_stores(claim['releaseId'])
        self.check(not self.request('GET', report_url, 'publisher').get('missing'), '纯发布身份不得读取未领成员')
        self.request('GET', report_url, 'west', expected=403)
        review = self.prepare(3, 99, second['id'], pending=True)
        self.check(review['status'] == 'IN_REVIEW', '第三版应可由独立审核人继续处理')
        asset = self.request('GET', self.root + '/assets/' + self.asset, 'operator')
        self.check(asset['currentVersionId'] == second['id'], '待审版本不能替代正式版')
        west = self.request('GET', self.root + '/claim-catalog', 'west')['items']
        self.check(len(west) == 1 and not west[0]['myClaims'] and west[0]['releaseId'] == current_path.split('/')[-1], '西街店应仅能领取新版')
        result = self.request('POST', self.root + self.plan + '/coverage/recalculate', 'operator', key=str(uuid.uuid4()))
        self.check(result['run']['summary']['fullyCovered'], '已核验的最新指引应进入计划')


def check_commerce(base):
    """在另一个合成空间验收两款商品主图，验证匹配、幂等、修订继承和整包拦截。"""
    case = Scenario(base, {'requests': [], 'assertions': 0})
    root = case.workspace('a')
    # 直接使用仓库附带的可移植样例，检查四种行业模板均可保存且不带用户数据。
    for example in ['commerce', 'education', 'retail', 'manufacturing']:
        definition = json.loads((ROOT / 'web/src/templates/content-types' / (example + '.json')).read_text(encoding='utf-8'))
        case.check(definition.pop('format') == 'content-ai-ops.content-type.v1', '资料类型模板格式不符')
        saved = case.request('POST', root + '/content-types', 'a_admin', dict(definition, revision=0, enabled=True))
        case.check(saved == dict(definition, revision=1, enabled=True), '类型与审核配置必须往返一致')
    plan = case.plan('两款新品上架')
    path = root + '/plans/' + plan['id']
    requirements = path + '/requirements'
    for sku in ['001-A', '001-B']:
        rule = {'stableKey': sku, 'title': sku + ' 主图', 'typeCode': 'main_image', 'quantity': 1, 'required': True,
                'matchFields': {'SKU': sku}, 'exclusive': True, 'deadlineAt': case.date(1),
                'acceptanceItems': ['CONTENT_CORRECT'], 'changeReason': '按商品准备主图'}
        created = case.request('POST', requirements, 'a_operator', rule, 201)
        case.request('POST', requirements, 'a_operator', dict(rule, matchFields={'SKU': 'wrong'}), 409)
        legacy = {key: value for key, value in rule.items() if key not in ('stableKey', 'matchFields', 'exclusive')}
        changed = case.request('PATCH', requirements + '/' + created['requirementId'], 'a_operator',
                               dict(legacy, status='ACTIVE', lockVersion=created['lockVersion'], changeReason='旧客户端修订'))
        case.check(changed['exclusive'] and changed['matchFields'] == rule['matchFields'], '省略匹配配置不得放宽业务条件')
    current = case.request('GET', path, 'a_operator')
    case.request('POST', path + '/activate', 'a_operator', {'lockVersion': current['lockVersion']})
    # 文本仅代表不同商品素材，文件内容和类型均保持真实，不伪造图像格式。
    job = case.upload('product-a.txt', '合成商品 A 主图说明'.encode())
    asset = case.asset_from_job(job, '商品素材')
    version = case.version(asset, job['fileId'], '主图说明', kind='main_image', business_fields={'SKU': '001-A'}, extra_checks=('PRICE',))
    case.check(version['content']['typeRule']['revision'] == 1 and 'PRICE' in version['content']['acceptanceItems'], '正式版须带有核价要求')
    result = case.request('POST', path + '/coverage/recalculate', 'a_operator', key=str(uuid.uuid4()))
    case.check(result['run']['summary']['eligibleQuantity'] == 1 and result['run']['summary']['missingQuantity'] == 1,
               '仅有 A 款时不能把 B 款主图算作已备齐')
    case.check(result['gaps'][0]['stableKey'] == '001-B', '缺口必须是商品 B')
    release = case.request('POST', root + '/releases', 'a_operator', {
        'title': '上新准备', 'planId': plan['id'], 'items': [{'assetId': asset, 'versionId': version['id']}],
        'openFrom': case.date(-0.01), 'openUntil': case.date(15), 'timezone': 'UTC', 'note': '仅有 A 款',
    }, 201, key=str(uuid.uuid4()))
    link = root + '/releases/' + release['id']
    locked = case.request('POST', link + '/lock', 'a_publisher', {'lockVersion': release['lockVersion']})
    case.request('POST', link + '/receipts', 'a_publisher', {
        'releaseItemId': locked['items'][0]['id'], 'targetIdentity': '商品页', 'entryUrl': 'https://example.invalid/a',
        'evidence': '虚构回执', 'status': 'VERIFIED', 'note': '人工确认',
    }, 201, key=str(uuid.uuid4()))
    blockers = case.request('GET', link, 'a_publisher')['openBlockers']
    case.check(len(blockers) == 1 and '001-B' in blockers[0], '核验通过后仍必须指出缺少商品 B')
    case.request('POST', link + '/open', 'a_publisher', {'lockVersion': locked['lockVersion']}, 409)
    case.check(not case.request('GET', root + '/claim-catalog', 'a_consumer')['items'], '未满足需求时不能领取')
    check_typed_import(case, root)
    check_edition(case, root, 'course_guide', '课程讲义', {'课程编号': 'M-01'}, '教材版次', 'EDITION')
    check_edition(case, root, 'product_manual', '产品说明书', {'产品型号': 'M-01', '安全警示': 'true'}, '修订编号', 'MODEL')


def check_edition(case, root, kind, title, identity, edition, check):
    """同一课程或型号已有旧资料时，先确认旧版被排除，再用已核验的新版补齐。"""
    plan = case.plan(title + '换版')
    path = root + '/plans/' + plan['id']
    rule = {'stableKey': kind, 'title': title, 'typeCode': kind, 'quantity': 1, 'required': True,
            'matchFields': {**identity, edition: '02'}, 'deadlineAt': case.date(1),
            'acceptanceItems': ['CONTENT_CORRECT'], 'changeReason': '只使用第二版'}
    case.request('POST', path + '/requirements', 'a_operator', rule, 201)
    current = case.request('GET', path, 'a_operator')
    case.request('POST', path + '/activate', 'a_operator', {'lockVersion': current['lockVersion']})
    for number in ('01', '02'):
        label = title + '合成样例 ' + number
        job = case.upload(kind + '-' + number + '.txt', label.encode())
        asset = case.asset_from_job(job, label)
        case.version(asset, job['fileId'], label, kind=kind, business_fields={**identity, edition: number}, extra_checks=(check,))
        result = case.request('POST', path + '/coverage/recalculate', 'a_operator', key=str(uuid.uuid4()))
        summary = result['run']['summary']
        expected = int(number == '02')
        case.check(summary['eligibleQuantity'] == expected and summary['missingQuantity'] == 1 - expected,
                   title + '应按' + edition + '区分旧版和新版')
        case.check(any(reason['reason'] == 'FIELD_MISMATCH' for reason in result['lines'][0]['exclusions']),
                   title + '旧版应明确排除为字段不匹配')


def check_typed_import(case, root):
    """CSV 检查日期、必填和多选。预览后变更规则，确认时只拦截不再合格的行。"""
    batch = case.request('POST', root + '/upload-batches', 'a_operator', expected=201, key=str(uuid.uuid4()))['id']
    csv = ['title,type_code,file_key,field.SKU,field.含税价格,field.上架日期,field.颜色,field.销售渠道']
    for idx, (sku, price, date, color) in enumerate([('001', '99.00', '2028-02-29', '红色'), ('002', '12', '2028-03-01', '蓝色'),
                                                     ('003', '9', '2027-02-29', '黑色'), ('', '9', '2027-01-01', '黑色')]):
        filename = f'material-{idx}.txt'
        case.upload(filename, f'合成的扩展字段说明 {idx}'.encode(), batch=batch)
        csv.append(f'商品资料{idx},main_image,{filename},{sku},{price},{date},{color},自营店;旗舰店')
    preview = case.request('POST', root + '/import-jobs', 'a_operator', expected=201, key=str(uuid.uuid4()),
                           file=('typed.csv', ('\n'.join(csv) + '\n').encode(), 'text/csv'), fields={'batchId': batch})
    case.check([row['validationCode'] for row in preview['rows'][2:]] == ['INVALID_FIELD', 'INVALID_FIELD'], '真实 CSV 预览应拦截无效日期和缺少编号')
    rule = next(item for item in case.request('GET', root + '/content-types', 'a_admin') if item['code'] == 'main_image')
    next(field for field in rule['fields'] if field['name'] == '颜色')['options'].remove('蓝色')
    case.request('POST', root + '/content-types', 'a_admin', rule)
    result = case.request('POST', root + '/import-jobs/' + preview['id'] + '/confirm', 'a_operator', {'decisions': []})
    case.check(result['failedCount'] == 3 and result['pendingEvidenceCount'] == 1, '配置改变后应单独拒绝已不支持的蓝色行')
    asset = result['rows'][0]['resultAssetId']
    stored = case.request('GET', root + '/assets/' + asset + '/versions', 'a_operator')['items'][0]['content']
    case.check(stored['businessFields']['含税价格'] == '99' and stored['businessFields']['SKU'] == '001'
               and stored['businessFields']['销售渠道'] == '旗舰店;自营店' and stored['typeRule']['revision'] == 2, '确认后须按第二版审核规则规范化字段')


def main():
    """默认与终端同寿命，退出时清理本轮服务、临时库、日志及文件。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true', help='验证样例后立即退出')
    args = parser.parse_args()
    jar = ROOT / 'server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar'
    if not jar.is_file():
        parser.error('请先执行 mvn -f server/pom.xml package')
    password = secrets.token_urlsafe(16) + 'Aa5!'
    if not args.check:
        subprocess.run(['npm', 'run', 'build'], cwd=ROOT / 'web', check=True)
    with tempfile.TemporaryDirectory(prefix='retail-demo-') as tmp, postgres('retail') as (_, port):
        folder = Path(tmp)
        with api(jar, port, folder / 'files', folder / 'api.log') as base:
            demo = RetailDemo(base, {'requests': [], 'assertions': 0})
            demo.seed(password)
            print('演示数据验证通过。', flush=True)
            if args.check:
                demo.check_text_search()
                print('正式版问答、PDF 文字层、受派稿件与撤回正文检索验证通过。')
                demo.check_inbox()
                print('多角色消息中心和已读隔离验证通过。')
                demo.check_membership_change()
                demo.check_split_package()
                print('组织归属、调店、整包领取与全员确认口径验证通过。')
                check_commerce(base)
                print('电商素材缺件拦截、课程讲义版次与产品说明书修订匹配验证通过。')
                return
            with web_server(base, folder) as url:
                print(f'仅限本机试用，使用合成数据和开发扫描器。打开 {url}')
                print('本轮密码', password)
                for name, (display, _) in TEAM.items():
                    print('demo_' + name, display)
                print('先用 demo_operator 核对未领名单，再用 demo_west 领取新版、demo_publisher 核对旧版处置。')
                input('按回车结束并删除本次演示。')


if __name__ == '__main__':
    main()
