#!/usr/bin/env python3
"""从同一二进制套件构建两个行业应用，使用独立的 API、PostgreSQL 和文件卷实测规则。"""

import argparse
from contextlib import ExitStack
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
import uuid

from acceptance_scenario import Scenario
from backup_restore import backup, restore, verify as verify_backup
from package_extension_kit import digest, package
from run_acceptance import ROOT, api, postgres


def build(folder, kit, name):
    """两个工程分别复制到空目录，依赖和用户主目录不交叉，按项目锁再构建一次。"""
    project = folder / name
    project.mkdir()
    shutil.copytree(ROOT / 'extensions' / name, project / 'src')
    shutil.copytree(kit, project / 'kit')
    environment = {key: os.environ[key] for key in ('PATH', 'LANG', 'JAVA_HOME', 'SystemRoot') if key in os.environ}
    environment['HOME'] = str(project)
    command = [sys.executable, '-I', 'kit/assemble.py', '--project', 'src', '--platform-sha256', digest(kit / 'platform.lock.json')]
    for arguments in [['--out', 'app'], ['--out', 'repeat', '--locked', 'app/assembly.lock.json']]:
        subprocess.run(command + arguments, check=True, cwd=project, env=environment, timeout=90)
    if digest(project / 'app/assembly.lock.json') != digest(project / 'repeat/assembly.lock.json'):
        raise AssertionError('复建锁文件不一致')
    # 再改动一份独立副本，制品摘要不同必须在编译前被拦截。
    if name == 'education':
        changed = project / 'kit/lib/platform-runtime.jar'
        with changed.open('ab') as stream:
            stream.write(b'changed')
        attempt = subprocess.run(command + ['--out', 'invalid'], cwd=project, env=environment, capture_output=True, timeout=30)
        if attempt.returncode == 0 or (project / 'invalid').exists() or '平台制品与清单不一致' not in attempt.stderr.decode():
            raise AssertionError('制品变动未阻断构建')
        shutil.copyfile(kit / 'lib/platform-runtime.jar', changed)
    return project / 'app/application.jar'


class IndustryCase(Scenario):
    """通过真实 API 获取计划、授权、修订和清单信息。"""

    def initialize(self, name):
        """同名账号和稳定键分别在两个实例中创建。"""
        self.begin('检查 ' + name + ' 装配与默认停用')
        self.root = self.workspace('a')
        self.key = name + '-demo'
        self.module = self.root + '/extensions/' + self.key
        self.choices = self.root + '/plans/industry-rules'
        installed = self.request('GET', self.root + '/extensions', 'a_admin')
        self.check([x['key'] for x in installed] == [self.key] and installed[0]['status'] == 'DISABLED', '只安装项目声明模块')
        self.check(self.request('GET', self.choices, 'a_operator') == [], '默认不启用行业能力')
        self.request('GET', self.root + '/extensions', 'a_operator', expected=403)
        self.request('GET', self.choices, 'a_consumer', expected=403)
        self.target = {'grade': 'G8', 'edition': 'E2'} if name == 'education' else {'product': 'P1', 'region': 'EAST'}
        self.types = ['education-demo.paper'] if name == 'education' else ['sales-demo.brochure', 'sales-demo.case']
        self.flag = 'answers' if name == 'education' else 'approved'
        self.code = 'EDU-0001' if name == 'education' else 'SALE-0001'
        self.evidence = {'review_code': self.code, 'source_note': 'internal-source-45219'}
        self.requirement = {'stableKey': 'primary', 'title': '合成样例', 'typeCode': self.types[0], 'matchFields': self.target,
                            'quantity': 1, 'required': True, 'deadlineAt': self.date(1),
                            'acceptanceItems': ['CONTENT_CORRECT'], 'changeReason': '首次应用行业规则'}
        stale = self.preview('ENABLE', 0, 1)
        self.plan_path = self.root + '/plans/' + self.plan('行业规则验收')['id']
        self.request('POST', self.plan_path + '/requirements', 'a_operator', self.requirement, expected=409)
        self.confirm(stale, expected=409)
        pending = self.preview('ENABLE', 0, 1)
        self.confirm(pending, expected=428, condition=None)
        self.confirm(pending, expected=412, condition='"3"')
        self.confirm(pending, expected=403, actor='a_operator')
        self.confirm(pending)
        self.confirm(pending, expected=409)
        other = self.workspace('b')
        self.check(not self.request('GET', other + '/plans/industry-rules', 'b_operator'), '同一部署内其他空间不继承配置')
        self.request('GET', self.choices, 'b_operator', expected=403)
        self.request('POST', self.plan_path + '/requirements', 'a_operator', self.requirement, expected=409)
        self.requirement['bindingEpoch'] = 1
        self.first = self.request('POST', self.plan_path + '/requirements', 'a_operator', self.requirement, 201)
        if name == 'sales':
            self.request('POST', self.plan_path + '/requirements', 'a_operator',
                         dict(self.requirement, typeCode=self.types[1], stableKey='case', title='客户案例'), 201)
        plan = self.request('GET', self.plan_path, 'a_operator')
        self.request('POST', self.plan_path + '/activate', 'a_operator', {'lockVersion': plan['lockVersion']})

    def preview(self, action, epoch, behavior):
        """只有预检后的原参数才能确认。"""
        result = self.request('POST', self.module + '/preview', 'a_admin',
                              {'action': action, 'epoch': epoch, 'behavior': behavior})
        self.check(not result['blockers'], '本轮合成场景无依赖冲突')
        return result

    def confirm(self, plan, expected=200, condition='auto', actor='a_admin'):
        """成功回执重发不新增修订。"""
        path = self.module + '/' + plan['action'].lower()
        body = {'previewId': plan['previewId']}
        tag = '"' + str(plan['epoch']) + '"' if condition == 'auto' else condition
        key = str(uuid.uuid4())
        result = self.request('POST', path, actor, body, expected, key=key, if_match=tag)
        if expected == 200:
            replay = self.request('POST', path, actor, body, key=key, if_match=tag)
            self.check(result == replay and result['epoch'] == plan['epoch'] + 1, '重放不得改变代次')

    def publish(self, title, kind, flags, purpose='EXTERNAL'):
        """所有样本执行独立送审、许可核验和入库。"""
        job = self.upload(uuid.uuid4().hex + '.txt', title.encode())
        asset = self.asset_from_job(job, title)
        epoch = self.request('GET', self.choices, 'a_operator')[0]['epoch']
        result = self.version(asset, job['fileId'], title, kind, purpose,
                              business_fields={**self.target, **flags, **self.evidence},
                              extra_checks=('INDUSTRY_REVIEW',), binding_epoch=epoch)
        history = self.root + '/assets/' + asset + '/versions/' + result['id'] + '/quality-checks'
        checks = self.request('GET', history, 'a_operator')
        self.check([entry['action'] for entry in checks] == ['SUBMIT', 'APPROVE', 'PUBLISH'] and
                   all(entry['findings'][0]['severity'] == 'REVIEW' and entry['epoch'] == epoch for entry in checks),
                   '专业检查必须对应同一冻结版本，不能跳过人工审核')
        self.request('GET', history, 'b_operator', expected=403)
        return result

    def quality_cases(self):
        """逐阶段证明失败不改状态，未冻结的旧稿与伪造表单不能绕过行业要求。"""
        self.begin('行业绑定、审核签字与分阶段必填')
        job = self.upload('checks.txt', b'synthetic-quality')
        asset = self.asset_from_job(job, '专业检查样本')
        path = self.root + '/assets/' + asset + '/versions'
        base = dict(title='专业检查', typeCode=self.types[0], tags=[], fileIds=[job['fileId']],
                    sourceLicense=self.source(), businessFields=self.target)
        reviewer = self.accounts['a_reviewer']['userId']

        def create(data, expected=201):
            """每条命令保持独立幂等身份。"""
            return self.request('POST', path, 'a_operator', {'content': data}, expected, key=str(uuid.uuid4()))

        plain = dict(base, typeCode='guide', businessFields={})
        old = create(plain)
        create(base, 409)
        create(dict(base, bindingEpoch=2), 409)
        create(dict(base, bindingEpoch=1, businessFields=dict(self.target, unknown='x')), 400)
        rules = self.request('GET', self.root + '/content-types', 'a_operator')
        rule = next(row for row in rules if row['code'] == self.types[0])
        self.check(rule['industry']['epoch'] == 1 and set(rule['industry']['searchable']) == set(self.target), '类型目录独立下发字段用途')
        fake = dict(rule, checks=[], industry=None)
        self.request('POST', self.root + '/content-types', 'a_admin', fake, 400)
        del fake['industry']
        self.request('POST', self.root + '/content-types', 'a_admin', fake, 409)
        for fields, reason in [(self.target, 'review_code'), (dict(self.target, review_code='invalid'), self.code)]:
            draft = create(dict(base, businessFields=fields, bindingEpoch=1, typeRule=fake))
            item = path + '/' + draft['id']
            self.check('INDUSTRY_REVIEW' in draft['content']['acceptanceItems'], '服务端必须补回行业审核项')
            problem = self.request('POST', item + '/submit', 'a_operator', dict(lockVersion=draft['lockVersion'], reviewerId=reviewer), 409)
            self.check(reason in problem['detail'] and self.request('GET', item, 'a_operator')['status'] == 'DRAFT', '检查失败须定位问题并保留草稿')
            self.check(not self.request('GET', item + '/quality-checks', 'a_operator'), '拦截不得写入成功的送审记录')
        create(plain, 409)
        self.request('POST', path + '/' + old['id'] + '/submit', 'a_operator', dict(lockVersion=old['lockVersion'], reviewerId=reviewer), 409)
        draft = create(dict(base, bindingEpoch=1, businessFields=dict(self.target, review_code=self.code)))
        item = path + '/' + draft['id']
        submitted = self.request('POST', item + '/submit', 'a_operator', dict(lockVersion=draft['lockVersion'], reviewerId=reviewer))
        checks = dict(CONTENT_CORRECT=True, FORMAT_READABLE=True, PURPOSE_MATCH=True)
        body = dict(lockVersion=submitted['lockVersion'], approved=True, checks=checks, reason='合成复核')
        self.request('POST', item + '/review', 'a_reviewer', body, 409)
        checks['INDUSTRY_REVIEW'] = True
        approved = self.request('POST', item + '/review', 'a_reviewer', body)
        licensed = self.request('POST', item + '/license', 'a_publisher', dict(lockVersion=approved['lockVersion'], decision='VERIFIED', reason='已核验'))
        scope = {'purpose': 'EXTERNAL', 'audience': 'consultants', 'channel': 'LOCAL', 'region': 'CN', 'from': self.date(0), 'until': self.date(30)}
        problem = self.request('POST', item + '/publish', 'a_publisher', dict(lockVersion=licensed['lockVersion'], scope=scope), 409)
        self.check('source_note' in problem['detail'] and self.request('GET', item, 'a_operator')['status'] == 'APPROVED', '缺入库依据时不得切换正式版')
        self.pending = create(dict(base, bindingEpoch=1, businessFields={**self.target, **self.evidence}))

    def field_visibility(self, version, enabled):
        """按业务真实值验证允许检索和导出的范围，停用后暂停输出。"""
        for term in [self.code, self.evidence['source_note'], *self.target.values()]:
            result = self.request('GET', self.root + '/assets?keyword=' + term, 'a_operator')
            self.check(any(item['id'] == version['assetId'] for item in result['items']) == (enabled and term in self.target.values()), '检索必须遵循行业字段用途')
        details = self.request('GET', self.root + '/exports/business/details', 'a_operator')
        row = next(item for item in details['assetVersions'] if item['id'] == version['id'])
        self.check(row['business_fields'] == (self.target if enabled else {}), '导出只能保留行业允许的字段')
        self.check(all(value not in json.dumps(details) for value in self.evidence.values()), '导出不得夹带审核编号与内部说明')

    def csv_preview(self, prefix):
        """在一份 CSV 中混合有效行业行、错误行和普通行。"""
        batch = self.request('POST', self.root + '/upload-batches', 'a_operator', expected=201)['id']
        lines = ['external_key,title,type_code,file_key,source_label,license_ref,valid_from,valid_to,field.grade,field.edition,field.answers,field.extra']
        for number, values in enumerate(['G8,E2,true,', 'G8,E2,maybe,', ',E2,true,', 'G8,E2,true,x', ',,,']):
            key = prefix + str(number)
            name = key + '.txt'
            self.upload(name, key.encode(), batch=batch)
            kind = self.types[0] if number < 4 else 'guide'
            lines.append(f'{key},批量样例{key},{kind},{name},自制,DEMO,2020-01-01,2099-01-01,{values}')
        preview = self.request('POST', self.root + '/import-jobs', 'a_operator', file=('test.csv', '\n'.join(lines).encode(), 'text/csv'),
                               fields={'batchId': batch, 'mapping': '{}'}, expected=201, key=str(uuid.uuid4()))
        self.check([row['rowNo'] for row in preview['rows'] if row['suggestedResult'] == 'FAILED'] == [3, 4, 5], '预览应定位布尔格式、必填和未定义字段')
        return self.root + '/import-jobs/' + preview['id'] + '/confirm'

    def delivery(self):
        """使用独立的年级条件实测派单、稿件审核和正式版本继承。"""
        self.begin('行业制作单冻结、补录与入库')
        plan_path = self.root + '/plans/' + self.plan('行业补录')['id']
        epoch = self.request('GET', self.choices, 'a_operator')[0]['epoch']
        target = dict(self.target, grade='G9')
        revision = dict(self.requirement, bindingEpoch=epoch, matchFields=target)
        self.request('POST', plan_path + '/requirements', 'a_operator', dict(revision, matchFields=dict(target, review_code=self.code)), 400)
        self.request('POST', plan_path + '/requirements', 'a_operator', revision, 201)
        plan = self.request('GET', plan_path, 'a_operator')
        self.request('POST', plan_path + '/activate', 'a_operator', {'lockVersion': plan['lockVersion']})
        gap = self.request('POST', plan_path + '/coverage/recalculate', 'a_operator', key=str(uuid.uuid4()))['gaps'][0]
        order = self.request('POST', self.root + '/work-orders', 'a_operator', {
            'gapId': gap['id'], 'requirementRevisionId': gap['requirementRevisionId'], 'path': 'CREATE', 'title': '九年级补充题',
            'formatSpec': '合成文本', 'quantity': 1, 'assigneeId': self.accounts['a_producer']['userId'],
            'reviewerId': self.accounts['a_reviewer']['userId'], 'dueAt': self.date(.5)}, 201, key=str(uuid.uuid4()))
        path = self.root + '/work-orders/' + order['id']
        order = self.request('POST', path + '/accept', 'a_producer', dict(lockVersion=order['lockVersion']))
        job = self.upload('delivery.txt', b'grade-nine-delivery', 'a_producer')
        self.request('POST', self.root + '/upload-jobs/' + job['id'] + '/confirm', 'a_producer',
                     dict(action='LINK_EXISTING', assetId=order['stagingAssetId']))
        fields = dict(self.evidence, answers='true', proofread='true')
        body = dict(lockVersion=order['lockVersion'], title='九年级样卷', fileIds=[job['fileId']], sourceLicense=self.source(),
                    evidence={'CONTENT_CORRECT': '核对内容', 'INDUSTRY_REVIEW': '核对教研依据'}, businessFields=fields)
        for invalid, status in [(dict(fields, grade='G8'), 400), (dict(fields, review_code='error'), 409)]:
            self.request('POST', path + '/deliverables', 'a_producer', dict(body, businessFields=invalid), status, key=str(uuid.uuid4()))
        incomplete = dict(body, businessFields=dict(review_code=self.code))
        missing = self.request('POST', path + '/deliverables', 'a_producer', incomplete, 201, key=str(uuid.uuid4()))
        pending = self.request('GET', path, 'a_reviewer')['order']
        review_path = path + '/deliverables/' + missing['id'] + '/review'
        decision = dict(lockVersion=pending['lockVersion'], approved=True, reason='核查入库条件',
                        checks={'CONTENT_CORRECT': 'PASS', 'INDUSTRY_REVIEW': 'PASS'})
        problem = self.request('POST', review_path, 'a_reviewer', decision, 409)
        self.check('source_note' in problem['detail'], '批准后无法补录，缺入库字段时须保留退回机会')
        self.request('POST', review_path, 'a_reviewer', dict(decision, approved=False, reason='补充来源说明',
                     checks={'CONTENT_CORRECT': 'PASS', 'INDUSTRY_REVIEW': 'ISSUE'}))
        body['lockVersion'] = self.request('GET', path, 'a_producer')['order']['lockVersion']
        draft = self.request('POST', path + '/deliverables', 'a_producer', body, 201, key=str(uuid.uuid4()))
        detail = self.request('GET', path, 'a_reviewer')
        saved = next(row for row in detail['deliverables'] if row['id'] == draft['id'])
        self.check(draft['businessFields'] == {**target, **fields} == saved['businessFields'], '稿件必须合并并冻结需求字段')
        self.check([r['action'] for r in detail['qualityChecks'][missing['id']]] == ['SUBMIT'], '退回稿不得伪造批准记录')
        self.check(detail['qualityChecks'][draft['id']][0]['findings'][0]['evidence'] == 'review_code', '审核人须能看到本稿的检查依据')
        review = dict(lockVersion=detail['order']['lockVersion'], approved=True, reason='独立核对',
                      checks={'CONTENT_CORRECT': 'PASS', 'INDUSTRY_REVIEW': 'PASS'})
        self.request('POST', path + '/deliverables/' + draft['id'] + '/review', 'a_reviewer', review)
        detail = self.request('GET', path, 'a_publisher')
        self.check([r['action'] for r in detail['qualityChecks'][draft['id']]] == ['SUBMIT', 'APPROVE'], '送审与批准分别检查')
        final = self.request('POST', path + '/publish', 'a_publisher', dict(lockVersion=detail['order']['lockVersion']))
        url = self.root + '/assets/' + order['stagingAssetId'] + '/versions/' + final['publishedVersionId']
        content = self.request('GET', url, 'a_operator')['content']
        self.check(content['bindingEpoch'] == epoch and content['businessFields'] == draft['businessFields'], '正式版本须沿用派单代次和审核稿的字段')
        self.check([r['action'] for r in self.request('GET', url + '/quality-checks', 'a_operator')] == ['PUBLISH'], '入库结论须指向正式资产版本')

        self.issued = url
        self.order_path = path
        self.approved_draft = draft['id']
        self.delivery_fields = draft['businessFields']

    def coverage(self, eligible, ready, behavior=1):
        """数字、规则版本与合成事实逐项核对。"""
        view = self.request('POST', self.plan_path + '/coverage/recalculate', 'a_operator', key=str(uuid.uuid4()))
        summary = view['run']['summary']
        self.check((summary['eligibleQuantity'], summary['readyQuantity'], summary['missingQuantity']) ==
                   (eligible, ready, len(self.types) - eligible), '合格、就绪或缺件数量与真值不符')
        rules = view['run']['inputWatermark']['industryRules']
        self.check(len(rules) == len(self.types) and all(x['behavior'] == behavior for x in rules), '本次须使用原需求的行为')
        return view

    def insights(self, view, expected, version=1):
        """分子、分母与去重数使用独立预期，检查原修订及跨空间边界。"""
        run = view['run']
        self.check(run['inputWatermark']['industrySnapshots'] == 1, '仅当前模块的同代次需求参与汇总')
        path = self.plan_path + '/coverage/runs/' + run['id'] + '/industry-insights'
        self.request('GET', path, 'b_operator', expected=403)
        self.request('GET', path, 'a_consumer', expected=403)
        self.request('GET', path.replace(run['id'], str(uuid.uuid4())), 'a_operator', expected=404)
        data = self.request('GET', path, 'a_operator')
        self.check(data['runId'] == run['id'] and data['inputEpoch'] == run['inputWatermark']['inputEpoch'], '指标必须定位原批次和水位')
        entry = data['snapshots'][0]
        self.check(len(data['snapshots']) == 1 and entry['module'] == self.key and entry['behavior'] == version, '精确行业和原版本')
        self.check([m['value'] for m in entry['totals']] == expected and all(m['version'] == version for m in entry['totals']), '统计必须与独立真值一致')
        self.check(entry['totals'][0]['denominator'] == len(self.types) and entry['totals'][1]['denominator'] == len(self.types), '合格和就绪都使用目标份数')
        self.check(len(entry['groups']) == 1 and entry['groups'][0]['values'] == self.target and entry['groups'][0]['metrics'] == entry['totals'], '分组只用原始条件')
        self.check({row['revisionId'] for row in data['evidence']} == set(entry['groups'][0]['revisionIds']) ==
                   {line['requirementRevisionId'] for line in view['lines']}, '逐项证据必须一致')
        self.check('review_code' not in json.dumps(data) and 'source_note' not in json.dumps(data), '内部字段禁止进入统计')
        return path, data

    def tool_cases(self, view):
        """使用认证会话查询精确批次，禁止模型或调用方指定范围外的条件。"""
        self.begin('行业工具只读证据 ' + self.key)
        path = self.plan_path + '/coverage/runs/' + view['run']['id'] + '/industry-tools'
        params = dict(key=self.key + '.find_gaps', epoch=1, status='MISSING', group=0)
        self.request('POST', path, 'b_operator', params, 403)
        self.request('POST', path, 'a_consumer', params, 403)
        for forged in [dict(actor='a_admin'), dict(workspaceId=self.ws['b']), dict(limit=11), dict(group=50), dict(status='ALL')]:
            self.request('POST', path, 'a_operator', {**params, **forged}, 400)
        self.request('POST', path, 'a_operator', dict(params, key='unknown.tool'), 409)
        self.request('POST', path, 'a_operator', dict(params, epoch=99), 409)
        for status, field in [('MISSING', 'missingQuantity'), ('PENDING', 'pendingListingQuantity')]:
            answer = self.request('POST', path, 'a_operator', dict(params, status=status))
            expected = {line['requirementRevisionId'] for line in view['lines'] if line[field] > 0}
            self.check(set(answer['revisionIds']) == expected and not answer['more'] and answer['runId'] == view['run']['id'] and
                       answer.get('reason') == (None if expected else 'NO_MATCH'), '不能放宽到其他条件或泄漏其他需求')
        self.tool_request = path, params

    def report_case(self, view, expected, version=1):
        """预览、重放和受限导出都使用指定批次的冻结口径。"""
        self.begin('核对行业统计、报告与导出 ' + self.key)
        path, data = self.insights(view, expected, version)
        self.original_insights = path, data
        self.check(data['snapshots'][0]['policy']['templates'][0]['exports'] == sorted(data['snapshots'][0]['policy']['templates'][0]['exports']), '格式顺序在进程之间须稳定')
        actor = 'a_operator'
        template = self.key + '.preparation'
        catalog = self.root + '/report-templates'
        self.check(template in [o['key'] for o in self.request('GET', catalog, actor)], '已启用模板须可见')
        self.check(template not in [o['key'] for o in self.request('GET', self.ws['b'] + '/report-templates', 'b_operator')], '另一空间不得继承模板')
        params = dict(template=template, sourceId=self.plan_path.split('/')[-1], runId=data['runId'],
                      bindingEpoch=data['snapshots'][0]['epoch'], details=True, feedback=False)
        preview = self.root + '/reports/preview'
        self.request('POST', preview, 'a_consumer', dict(parameters=params), 403)
        self.request('POST', preview, actor, dict(parameters=dict(params, bindingEpoch=999)), 409)
        self.request('POST', preview, actor, dict(parameters=dict(params, sourceId=str(uuid.uuid4()))), 404)
        self.request('POST', preview, actor, dict(parameters=dict(params, template='unknown.report')), 409)
        self.request('POST', preview, actor, dict(parameters=dict(params, template='core.readiness')), 400)
        result = self.request('POST', preview, actor, dict(parameters=params))
        doc = result['document']
        self.check(doc['batchId'] == data['runId'] and doc['templateVersion'] == version and
                   [row['metric'] for row in doc['metrics']] == data['snapshots'][0]['totals'], '预览和批次应逐项一致')
        self.check({row['sourceId'] for row in doc['rows']} == {row['revisionId'] for row in data['evidence']}, '报告必须能回到原需求证据')
        self.check(all(value not in json.dumps(doc) for value in self.evidence.values()), '报告不得夹带内部证据')

        def wait(job):
            """轮询真实队列，不能用已入队代替成功。"""
            deadline = time.monotonic() + 30
            while job['status'] in ('QUEUED', 'RUNNING') and time.monotonic() < deadline:
                time.sleep(.3)
                job = self.request('GET', self.root + '/jobs/' + job['id'], actor)
            self.check(job['status'] == 'SUCCEEDED', '行业报告作业未成功')
            return job['id']

        wait(self.request('POST', self.root + '/reports', actor, dict(token=result['versionId']), key=str(uuid.uuid4())))
        self.report_path = self.root + '/report-versions/' + result['versionId']
        self.report_doc = doc
        self.check(self.request('GET', self.report_path, actor)['document'] == doc, '行业报告确认后原样重放')
        exports = self.report_path + '/exports'
        if self.key == 'education-demo':
            self.request('POST', exports, actor, dict(format='MARKDOWN'), 403, key=str(uuid.uuid4()))
        job = wait(self.request('POST', exports, actor, dict(format='CSV'), key=str(uuid.uuid4())))
        self.file_path = self.root + '/exports/' + job + '/content'
        text = self.request('GET', self.file_path, actor, binary=True).decode('utf-8-sig')
        self.check(all(value in text for value in (template, data['runId'], self.key + '.coverage', *self.target.values())) and
                   all(value not in text for value in self.evidence.values()), '导出包含原模板批次与可导出的维度')

    def open(self, versions, blocked=False):
        """先取得全部人工回执，再检查整包资格，验证开放入口不能绕过规则。"""
        release = self.request('POST', self.root + '/releases', 'a_operator', {
            'title': '合成整包', 'planId': self.plan_path.split('/')[-1],
            'items': [{'assetId': v['assetId'], 'versionId': v['id']} for v in versions],
            'openFrom': self.date(-.01), 'openUntil': self.date(15), 'timezone': 'UTC', 'note': '合成渠道'},
            201, key=str(uuid.uuid4()))
        path = self.root + '/releases/' + release['id']
        release = self.request('POST', path + '/lock', 'a_publisher', {'lockVersion': release['lockVersion']})
        for item in release['items']:
            self.request('POST', path + '/receipts', 'a_publisher', {'releaseItemId': item['id'],
                         'targetIdentity': '合成渠道', 'entryUrl': 'https://example.invalid/demo', 'evidence': '核验记录',
                         'status': 'VERIFIED', 'note': '仅用于测试'}, 201, key=str(uuid.uuid4()))
        self.request('POST', path + '/open', 'a_publisher', {'lockVersion': release['lockVersion']}, 409 if blocked else 200)
        return path + '/items/' + release['items'][0]['id'] + '/claims'

    def education(self):
        """旧需求沿用旧行为，新修订才使用新版本。"""
        self.initialize('education')
        bad = self.publish('无答案', self.types[0], {'answers': 'false'})
        self.publish('待核对', self.types[0], {})
        rejected = self.coverage(0, 0)
        self.tool_cases(rejected)
        self.check({x['reason'] for x in rejected['lines'][0]['exclusions']} == {'INDUSTRY_MISMATCH', 'INDUSTRY_REVIEW'},
                   '待复核与确定不符分开')
        self.open([bad], blocked=True)
        self.publish('答案完整', self.types[0], {'answers': 'true'})
        self.coverage(1, 0)
        self.report_case(rejected, [0, 0, 1, 1, 0, 0])
        self.quality_cases()
        self.begin('行业导入预览与确认')
        confirmed = self.request('POST', self.csv_preview('saved'), 'a_operator', {'decisions': []})
        self.check(confirmed['createdCount'] == 2 and confirmed['failedCount'] == 3, '普通和行业有效行须分别创建')
        row = confirmed['rows'][0]
        saved = self.request('GET', self.root + '/assets/' + row['resultAssetId'] + '/versions/' + row['resultVersionId'], 'a_operator')
        self.check(saved['content']['typeRule']['industry']['epoch'] == 1, 'CSV 创建的版本须绑定确认的行业代次')
        delayed = self.csv_preview('stale')
        self.confirm(self.preview('CONFIGURE', 1, 2))
        changed = self.request('POST', delayed, 'a_operator', {'decisions': []})
        self.check(changed['createdCount'] == 1 and changed['failedCount'] == 4 and changed['rows'][0]['resultCode'] == 'INVALID_FIELD', '换代后仅普通有效行可确认')
        self.coverage(1, 0)
        update = dict(self.requirement, lockVersion=self.first['lockVersion'], status='ACTIVE')
        del update['stableKey']
        path = self.plan_path + '/requirements/' + self.first['requirementId']
        self.request('PATCH', path, 'a_operator', update, expected=409)
        self.request('PATCH', path, 'a_operator', dict(update, typeCode='paper'), expected=409)
        self.request('PATCH', path, 'a_operator', dict(update, bindingEpoch=2))
        self.coverage(0, 0, 2)
        good = self.publish('已校对答案', self.types[0], {'answers': 'true', 'proofread': 'true'})
        self.coverage(1, 0, 2)
        self.open([bad, good], blocked=True)
        self.open([good])
        ready = self.coverage(1, 1, 2)
        self.insights(ready, [100, 100, 0, 0, 0, 1], 2)
        return ready

    def sales(self):
        """西区资料、仅限内部、缺少对客确认的东区案例均不能计入。"""
        self.initialize('sales')
        manual = self.publish('东区手册', self.types[0], {'approved': 'true'})
        self.field_visibility(manual, True)
        self.publish('西区案例', self.types[1], {'approved': 'true', 'region': 'WEST'})
        self.publish('内部案例', self.types[1], {'approved': 'true'}, 'INTERNAL')
        bad = self.publish('未确认案例', self.types[1], {'approved': 'false'})
        first = self.coverage(1, 0)
        counts = first['run']['inputWatermark']['industryDecisions']
        self.check(sum(counts.values()) == 2, '地区和许可不符的候选不能到达行业规则')
        self.tool_cases(first)
        self.report_case(first, [50, 0, 1, 1, 1, 1])
        self.open([bad], blocked=True)
        verified = self.publish('东区案例', self.types[1], {'approved': 'true'})
        self.coverage(2, 0)
        claim = self.open([manual, verified])
        ready = self.coverage(2, 2)
        self.check(ready['run']['summary']['fullyCovered'], '两项渠道核验后整包应就绪')
        return claim, verified

    def grouped_sales(self):
        """同一销售计划中验证跨分组聚合、跨代次隔离、工具上限与报告分享撤权。"""
        self.begin('销售多地区、分代统计与定向分享')
        actor = 'a_operator'
        path = self.root + '/plans/' + self.plan('区域资料复核')['id']
        # 两份东区需求可以复用已合格的同一份手册，西区另缺三份。可选项不参与汇总。
        for index, (region, quantity, required) in enumerate([('EAST', 1, True), ('EAST', 1, True), ('WEST', 3, True), ('WEST', 5, False)]):
            body = dict(self.requirement, stableKey='area-' + str(index), matchFields=dict(self.target, region=region),
                        title='区域手册 ' + str(index), bindingEpoch=3, quantity=quantity, required=required)
            self.request('POST', path + '/requirements', actor, body, 201)
        self.confirm(self.preview('CONFIGURE', 3, 2))
        for index in range(11):
            self.request('POST', path + '/requirements', actor, dict(self.requirement, stableKey='new-' + str(index),
                         title='二次核验手册 ' + str(index), bindingEpoch=4), 201)
        plan = self.request('GET', path, actor)
        self.request('POST', path + '/activate', actor, dict(lockVersion=plan['lockVersion']))
        request_key = str(uuid.uuid4())
        run = self.request('POST', path + '/coverage/recalculate', actor, key=request_key)['run']
        self.check(self.request('POST', path + '/coverage/recalculate', actor, key=request_key)['run']['id'] == run['id'], '重放不得重复写入行业快照')
        base = path + '/coverage/runs/' + run['id']
        data = self.request('GET', base + '/industry-insights', actor)
        epochs = {s['epoch']: s for s in data['snapshots']}
        self.check(set(epochs) == {3, 4} and len(data['evidence']) == 14, '按原代次切分且排除可选项')
        self.check([m['value'] for m in epochs[3]['totals']] == [40, 0, 1, 3, 2, 1], '跨组汇总按二除以五并按版本去重')
        self.check([m['value'] for m in epochs[4]['totals']] == [0, 0, 11, 11, 0, 0], '新版不继承旧判定')
        groups = epochs[3]['groups']
        self.check(len(groups) == 2 and {g['values']['region']: g['metrics'][0]['value'] for g in groups} == {'EAST': 100, 'WEST': 0}, '按地区独立统计')
        query = dict(key=self.key + '.find_gaps', epoch=3, status='MISSING')
        for i, group in enumerate(groups):
            answer = self.request('POST', base + '/industry-tools', actor, dict(query, group=i))
            expected = group['revisionIds'] if group['values']['region'] == 'WEST' else []
            self.check(answer['revisionIds'] == expected, '只查所选地区的缺件，不放宽范围')
        answer = self.request('POST', base + '/industry-tools', actor, dict(query, epoch=4))
        self.check(answer['more'] and len(set(answer['revisionIds'])) == 10 and
                   set(answer['revisionIds']) <= set(epochs[4]['groups'][0]['revisionIds']), '超过十条时标记还有更多，不泄漏其他代次')
        self.request('GET', self.plan_path + '/coverage/runs/' + run['id'] + '/industry-insights', actor, expected=404)
        params = dict(template=self.key + '.preparation', sourceId=plan['id'], runId=run['id'], bindingEpoch=3, details=True, feedback=False)
        doc = self.request('POST', self.root + '/reports/preview', actor, dict(parameters=params))['document']
        self.check(len(doc['rows']) == 3 and [r['metric'] for r in doc['metrics']] == epochs[3]['totals'], '行业报告只包含指定代次的原始需求')
        recipient = 'a_publisher'
        target = dict(username=self.accounts[recipient]['username'], expiresAt=self.date(1))
        self.request('POST', self.report_path + '/shares', actor, target, 403, key=str(uuid.uuid4()))

        def grant_reader(allow):
            """仅调整隔离验收成员的角色，复核分享访问资格。"""
            member = self.request('GET', self.root + '/members/me', recipient)
            self.request('PUT', self.root + '/members/' + member['userId'], 'a_admin', {
                'roles': ['PUBLISHER', 'VIEWER'] if allow else ['PUBLISHER'], 'status': 'ACTIVE', 'lockVersion': member['lockVersion']})

        grant_reader(True)
        share = self.request('POST', self.report_path + '/shares', actor, target, key=str(uuid.uuid4()))
        link = self.root + '/report-shares/' + share['id']
        self.check(self.request('GET', link, recipient)['document'] == self.report_doc, '分享须保持原报告统计')
        grant_reader(False)
        self.request('GET', link, recipient, expected=403)
        self.request('DELETE', link, actor)

    def disable(self, epoch, behavior):
        """已绑定的清单和需求均进入影响预览，历史仍可查。"""
        previous = self.request('GET', self.plan_path + '/coverage', 'a_operator')['run']
        plan = self.preview('DISABLE', epoch, behavior)
        self.check(plan['requirements'] == len(self.types) and plan['releases'] >= 1, '预检须显示受影响清单和需求')
        self.confirm(plan)
        tool, params = self.tool_request
        self.request('POST', tool, 'a_operator', params, 409)
        original, before = self.original_insights
        replay = self.request('GET', original, 'a_operator')
        self.check(replay == dict(before, stale=True), '停用和换代只改变时效标记，不得回填统计')
        self.check(self.request('GET', self.report_path, 'a_operator')['document'] == self.report_doc, '报告所有者可查看原版')
        self.request('GET', self.file_path, 'a_operator', expected=409)
        self.request('POST', self.root + '/reports/preview', 'a_operator', dict(parameters=self.report_doc['parameters']), 409)
        self.request('POST', self.plan_path + '/coverage/recalculate', 'a_operator', expected=409, key=str(uuid.uuid4()))
        old = self.request('GET', self.plan_path + '/coverage', 'a_operator')
        self.check(old['stale'] and old['run'] == previous, '停用不能覆盖原成功批次')


def restore_industry(case, database, project, jar):
    """从已停机的教育实例备份，在新库和新卷核对字段、导入、审核与入库证据。"""
    case.begin('教育模块带数据冷恢复')
    bundle = project / 'frozen'
    files = project / 'restored-files'
    backup(database, project / 'files', bundle)
    verify_backup(database, project / 'files', bundle)
    tables = json.loads((bundle / 'manifest.json').read_text())['database']['tables']
    for name, count in {'industry_version': 10, 'industry_import': 2, 'industry_delivery': 2, 'industry_check': 18,
                        'industry_snapshot': 9, 'report_job': 2, 'report_snapshot': 1}.items():
        case.check(tables[name]['rows'] == count, f'独立合成真值 {name} 应为 {count} 条，实得 {tables[name]["rows"]}')
    with postgres('education-recovery') as (target, port):
        restore(target, files, bundle)
        verify_backup(target, files, bundle)
        with api(jar, port, files, project / 'restored.log') as base:
            case.base_url = base
            for who in ('a_operator', 'a_reviewer', 'b_operator'):
                case.login(who)
            case.coverage(1, 1, 2)
            original, before = case.original_insights
            case.check(case.request('GET', original, 'a_operator') == dict(before, stale=True), '恢复后保持最初的指标与贡献')
            case.check(case.request('GET', case.report_path, 'a_operator')['document'] == case.report_doc, '恢复后报告原版不变')
            checks = case.request('GET', case.issued + '/quality-checks', 'a_operator')
            case.check(len(checks) == 1 and checks[0]['action'] == 'PUBLISH' and checks[0]['epoch'] == 4, '恢复原始入库记录')
            case.request('GET', case.issued + '/quality-checks', 'b_operator', expected=403)
            detail = case.request('GET', case.order_path, 'a_reviewer')
            draft = next(item for item in detail['deliverables'] if item['id'] == case.approved_draft)
            case.check(draft['businessFields'] == case.delivery_fields and
                       [row['action'] for row in detail['qualityChecks'][draft['id']]] == ['SUBMIT', 'APPROVE'], '恢复原审核稿和全部证据')


def verify(folder, jar, include_web=False):
    """同一套件、两个独立应用，各自构建并启动，使用只属于本次演练的临时库。"""
    kit = folder / 'platform'
    package(jar, kit, include_web)
    apps = {name: build(folder, kit, name) for name in ['education', 'sales']}
    report = {'assertions': 0, 'requests': [], 'stages': []}
    with ExitStack() as stack:
        _, sales_port = stack.enter_context(postgres('sales'))
        edu_db, edu_port = stack.enter_context(postgres('education'))
        sales_base = stack.enter_context(api(apps['sales'], sales_port, folder / 'sales/files', folder / 'sales/api.log'))
        sales = IndustryCase(sales_base, report)
        claim, verified = sales.sales()
        sales_lock = digest(folder / 'sales/app/assembly.lock.json')
        with api(apps['education'], edu_port, folder / 'education/files', folder / 'education/api.log') as base:
            education = IndustryCase(base, report)
            education.education()
        education.begin('缺少已启用规则的候选拒绝启动，恢复原装配')
        log = folder / 'missing.log'
        try:
            with api(jar, edu_port, folder / 'education/files', log):
                raise AssertionError('缺少教育模块的候选不允许启动')
        except RuntimeError:
            education.check('EXT_INCOMPATIBLE' in log.read_text(encoding='utf-8'), '启动失败必须明确定位到缺失的规则')
        sales.coverage(2, 2)
        recovered = ExitStack()
        stack.callback(recovered.close)
        education.base_url = recovered.enter_context(api(apps['education'], edu_port, folder / 'education/files',
                                                     folder / 'education/recovered.log'))
        for who in ('a_admin', 'a_operator'):
            education.login(who)
        education.coverage(1, 1, 2)
        education.disable(2, 2)
        draft = education.pending
        education.request('POST', education.root + '/assets/' + draft['assetId'] + '/versions/' + draft['id'] + '/submit', 'a_operator',
                          dict(lockVersion=draft['lockVersion'], reviewerId=education.accounts['a_reviewer']['userId']), 409)
        item = sales.request('POST', claim, 'a_consumer', expected=201, key=str(uuid.uuid4()))
        sales.check(item['status'] == 'ACTIVE', '教育停用不能中断销售的领取')
        sales.disable(1, 1)
        sales.field_visibility(verified, False)
        sales.check(not sales.request('GET', sales.root + '/claim-catalog', 'a_consumer')['items'], '停用后受众目录不能展示待领项')
        sales.check(not any(n['kind'] in ['CLAIM_COLLECT', 'CLAIM_CONFIRM'] for n in sales.request(
            'GET', sales.root + '/inbox', 'a_consumer')['items']), '停用后不能继续催领或催确认')
        sales.request('POST', sales.root + '/claims/' + item['id'] + '/view', 'a_consumer', expected=403)
        sales.request('POST', sales.root + '/assets/' + verified['assetId'] + '/versions/' + verified['id'] + '/withdraw',
                      'a_publisher', {'lockVersion': verified['lockVersion'], 'reason': '安全处置不应被行业模块阻止'})
        sales.confirm(sales.preview('ENABLE', 2, 1))
        sales.coverage(1, 0)
        sales.request('POST', sales.root + '/claims/' + item['id'] + '/view', 'a_consumer', expected=403)
        education.confirm(education.preview('ENABLE', 3, 2))
        education.coverage(1, 1, 2)
        for who in ('a_producer', 'a_reviewer', 'a_publisher'):
            education.login(who)
        education.delivery()
        recovered.close()
        restore_industry(education, edu_db, folder / 'education', apps['education'])
        sales.coverage(1, 0)
        sales.grouped_sales()
        sales.check(digest(folder / 'sales/app/assembly.lock.json') == sales_lock, '销售项目锁不能被教育重启改写')
        for file, checksum in json.loads((folder / 'sales/app/assembly.lock.json').read_text())['files'].items():
            sales.check(digest(folder / 'sales/app' / file) == checksum, '销售项目制品摘要变化')
    print('独立装配、规则切换、开放、停用与撤回验证通过，共', report['assertions'], '项断言。')


def main():
    """默认运行后删除本轮目录，可显式保留构建与脱敏日志用于排查。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=Path, default=ROOT / 'server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar')
    parser.add_argument('--artifacts', type=Path)
    parser.add_argument('--with-web', action='store_true', help='同时核对已构建的静态网页及依赖锁')
    args = parser.parse_args()
    if args.artifacts:
        args.artifacts.mkdir(parents=True, exist_ok=False)
        verify(args.artifacts.resolve(), args.jar.resolve(), args.with_web)
    else:
        with tempfile.TemporaryDirectory(prefix='industry-') as folder:
            verify(Path(folder), args.jar.resolve(), args.with_web)


if __name__ == '__main__':
    main()
