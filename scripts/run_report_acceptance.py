#!/usr/bin/env python3
"""用两空间合成流程和独立门店场景验证报告重放、导出与双方撤权。"""

from datetime import datetime, timedelta, timezone
from pathlib import Path
import tempfile
import time
import uuid

from acceptance_scenario import Scenario, SYNTHETIC_PASSWORD
from run_acceptance import ROOT, api, postgres
from run_retail_demo import RetailDemo


def check_reports(case):
    """只经正式接口修改合成成员和业务事实。"""
    fixtures = case.run()
    root = case.ws['a']
    actor = 'a_operator'
    request = case.request
    case.begin('三模板预览与确认')
    order = request('GET', fixtures['orderPath'], actor)['order']
    release = fixtures['releasePath'].split('/')[-1]

    def change(who, role, denied):
        """显式拒绝和恢复角色原有权限。"""
        member = request('GET', root + '/members/me', who)
        request('PUT', root + '/members/' + member['userId'], 'a_admin', {
            'roles': [role], 'status': 'ACTIVE', 'deniedPermissions': denied, 'lockVersion': member['lockVersion']})

    def wait(job):
        """轮询真实调度器，只接受成功交付。"""
        until = time.monotonic() + 30
        while job['status'] in ('QUEUED', 'RUNNING') and time.monotonic() < until:
            time.sleep(.35)
            job = request('GET', root + '/jobs/' + job['id'], actor)
        case.check(job['status'] == 'SUCCEEDED', '作业未成功')
        return job

    def generate(params, report=None):
        """预览、幂等重放、跨人确认、重复消费、按版本重放。"""
        body = {'parameters': dict(params, details=True)}
        if report:
            body['reportId'] = report
        preview = request('POST', root + '/reports/preview', actor, body)
        path = root + '/reports' + ('/' + report + '/regenerate' if report else '')
        token, key = {'token': preview['versionId']}, str(uuid.uuid4())
        request('POST', path, 'a_publisher', token, expected=404, key=key)
        job = request('POST', path, actor, token, key=key)
        replay = request('POST', path, actor, token, key=key)
        case.check(replay['id'] == job['id'], '重放不得新建作业')
        request('POST', path, actor, token, expected=409, key=str(uuid.uuid4()))
        wait(job)
        request('POST', root + '/jobs/' + job['id'] + '/retry', actor, expected=409)
        path = root + '/report-versions/' + preview['versionId']
        view = request('GET', path, actor)
        case.check(view['document'] == preview['document'], '预览与重放数据必须相同')
        request('GET', path, 'a_publisher', expected=404)
        request('GET', path, 'b_operator', expected=403)
        return view

    case.check(len(request('GET', root + '/report-templates', actor)) == 3, '运营可用三种模板')
    for who in ('a_admin', 'a_consumer'):
        case.check(not request('GET', root + '/report-templates', who), '管理或使用角色无整包统计权限')
    ready = generate({'template': 'core.readiness', 'sourceId': order['planId']})
    case.check('过时' in ready['warning'] and ready['document']['metrics'][0]['metric']['numerator'] == 3,
               '历史批次保留数值并警示过时')
    production = generate({'template': 'core.production', 'period': 'ALL'})
    case.check(production['document']['rows'][0]['sourceId'] == order['id'] and
               [x['metric']['value'] for x in production['document']['metrics']] == [100, 0, 1], '制作与审核对账')
    params = {'template': 'core.usage', 'sourceId': release, 'feedback': True}
    usage = generate(params)
    doc = usage['document']
    case.check(len(doc['rows']) == 3 and '未开放' in usage['warning'] and '反馈 1 条' in doc['notes'][-1], '失效与处置反馈')
    report = usage['reportId']
    version = root + '/report-versions/' + usage['versionId']
    exports = version + '/exports'
    request('POST', exports, actor, {'format': 'CSV'}, expected=403, key=str(uuid.uuid4()))
    change(actor, 'OPERATOR', [])
    case.begin('新版本、导出和定向分享')
    new = generate(dict(params, feedback=False), report)
    case.check(new['versionNo'] == 2 and new['document'] != doc and request('GET', version, actor)['document'] == doc,
               '重新生成不得覆盖旧版')
    directory = root + '/reports/' + report
    case.check(request('GET', directory, actor)['versionNo'] == 2 and
               request('GET', directory + '/versions?size=1', actor)['hasMore'], '历史版本可分页')
    case.check(len(request('GET', root + '/reports', actor)['items']) == 3, '报告目录按报告去重')
    for kind in ['CSV', 'HTML', 'MARKDOWN']:
        key = str(uuid.uuid4())
        job = wait(request('POST', exports, actor, {'format': kind}, key=key))
        request('POST', exports, actor, {'format': 'CSV' if kind != 'CSV' else 'HTML'}, expected=409, key=key)
        file = root + '/exports/' + job['id'] + '/content'
        text = request('GET', file, actor, binary=True).decode('utf-8-sig')
        case.check(all(x in text for x in ['core.claim_rate', '反馈 1 条', doc['batchId'], doc['rows'][0]['sourceId']]),
                   '三个格式均应包含原口径和原版证据')
        request('GET', file, 'a_publisher', expected=404)
    target = {'username': case.accounts['a_publisher']['username'], 'expiresAt': case.date(1)}
    for denied in [case.accounts['a_consumer']['username'], case.accounts['b_operator']['username'], 'qa_unknown_member']:
        request('POST', version + '/shares', actor, dict(target, username=denied), expected=403, key=str(uuid.uuid4()))
    share = request('POST', version + '/shares', actor, target, key=str(uuid.uuid4()))
    link = root + '/report-shares/' + share['id']
    case.check(request('GET', link, 'a_publisher')['document'] == doc, '收件人只能打开原版')
    request('GET', link, 'a_consumer', expected=403)
    request('POST', link + '/feedback', 'a_publisher', {'feedback': 'CHECK_DATA'})
    request('POST', link + '/feedback', actor, {'feedback': 'RESOLVED'})
    case.check(request('GET', version + '/shares', actor)['items'][0]['feedback'] == 'RESOLVED', '反馈已处理')
    change('a_publisher', 'PUBLISHER', ['FEEDBACK_READ'])
    request('GET', link, 'a_publisher', expected=403)
    change('a_publisher', 'PUBLISHER', [])
    change(actor, 'OPERATOR', ['EXPORT_DATA'])
    request('GET', link, 'a_publisher', expected=403)
    request('GET', file, actor, expected=403)
    request('DELETE', link, actor)
    change(actor, 'OPERATOR', [])
    request('GET', link, 'a_publisher', expected=403)
    case.check(not request('GET', root + '/report-shares', 'a_publisher')['items'], '撤销后分享从收件箱消失')


def check_retail_history(case):
    """将门店数量从一变成二，验证预览、重放、撤回和分享截止。"""
    case.seed(SYNTHETIC_PASSWORD)
    case.begin('新领取不会覆盖已预览的门店报告')
    root, request = case.root, case.request
    entry = request('GET', root + '/claim-catalog', 'west')['items'][0]
    release = entry['releaseId']
    body = {'parameters': {'template': 'core.usage', 'sourceId': release, 'details': True, 'feedback': False}}

    def confirm(preview, report=None):
        """生成后按版本原样交付，禁止后台刷新业务数字。"""
        path = root + '/reports' + ('/' + report + '/regenerate' if report else '')
        job = request('POST', path, 'operator', {'token': preview['versionId']}, key=str(uuid.uuid4()))
        deadline = time.monotonic() + 30
        while job['status'] in ('QUEUED', 'RUNNING') and time.monotonic() < deadline:
            time.sleep(.4)
            job = request('GET', root + '/jobs/' + job['id'], 'operator')
        case.check(job['status'] == 'SUCCEEDED', '门店报告生成成功')
        return root + '/report-versions/' + preview['versionId']

    old = request('POST', root + '/reports/preview', 'operator', body)
    case.create('/releases/' + release + '/items/' + entry['items'][0]['id'] + '/claims', 'west', None)
    path = confirm(old)
    report = old['reportId']
    new = request('POST', root + '/reports/preview', 'operator', dict(body, reportId=report))
    newer = confirm(new, report)
    for uri, preview, expected in [(path, old, 33.3), (newer, new, 66.7)]:
        view = request('GET', uri, 'operator')
        case.check(view['document'] == preview['document'] and view['document']['metrics'][0]['metric']['value'] == expected,
                   '旧版保留一人，下一版按两人统计')
        case.check(view['document']['metrics'][1]['metric']['value'] == 33.3, '新领取不能当作确认使用')
    target = {'username': 'demo_publisher', 'expiresAt': case.date(1)}
    request('POST', newer + '/shares', 'operator', target, expected=403, key=str(uuid.uuid4()))
    workspace = request('GET', '/workspaces', 'admin')['items'][0]
    case.check('EXPORT' not in workspace['enabledFeatures'], '门店模板默认关闭数据导出')
    request('PUT', root + '/features', 'admin', {
        'mode': workspace['mode'], 'enabledFeatures': [*workspace['enabledFeatures'], 'EXPORT'],
        'lockVersion': workspace['lockVersion']})
    target['expiresAt'] = case.date(-1)
    request('POST', newer + '/shares', 'operator', target, expected=400, key=str(uuid.uuid4()))
    until = datetime.now(timezone.utc) + timedelta(seconds=3)
    target['expiresAt'] = until.isoformat()
    share = request('POST', newer + '/shares', 'operator', target, key=str(uuid.uuid4()))
    link = root + '/report-shares/' + share['id']
    case.check(request('GET', link, 'publisher')['versionNo'] == 2, '分享仅指向第二版')
    time.sleep(max(0, (until - datetime.now(timezone.utc)).total_seconds()) + .1)
    request('GET', link, 'publisher', expected=403)
    case.check(not request('GET', root + '/report-shares', 'publisher')['items'], '分享到期后从收件箱消失')
    version_path = case.versions + case.current_version
    formal = request('GET', root + version_path, 'operator')
    case.transition(version_path, 'withdraw', 'publisher', formal, reason='检查历史报告边界')
    historical = request('GET', path, 'operator')
    case.check('未开放' in historical['warning'] and historical['document'] == old['document'], '撤回后只更新失效提示')


def main():
    """数据库和文件均属于本次运行，退出后自动销毁。"""
    jar = ROOT / 'server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar'
    with tempfile.TemporaryDirectory(prefix='content-report-') as temp, postgres('reports') as (_, port):
        folder = Path(temp)
        with api(jar, port, folder / 'files', folder / 'api.log') as base:
            case = Scenario(base, {'assertions': 0, 'requests': [], 'stages': []})
            check_reports(case)
            check_retail_history(RetailDemo(base, case.report))
            print('报告专项验收通过，共', case.report['assertions'], '项断言。')


if __name__ == '__main__':
    main()
