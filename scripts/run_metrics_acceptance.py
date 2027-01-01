#!/usr/bin/env python3
"""在隔离实例用真实工作流核对十一项运营指标、证据定位和错误权限。"""

from pathlib import Path
import tempfile

from acceptance_scenario import Scenario
from run_acceptance import ROOT, api, postgres


def check_metrics(case):
    """复用固定的两指南一案例流程，不直接修改审核、领取及冻结数据。"""
    fixtures = case.run()
    root = case.ws['a']
    order = case.request('GET', fixtures['orderPath'], 'a_operator')['order']
    coverage = case.request('GET', root + '/plans/' + order['planId'] + '/coverage', 'a_operator')
    case.check(coverage['stale'] and coverage['run']['summary']['readyQuantity'] == 3, '撤回后原批次保留并标记过时')
    metrics = coverage['metrics']
    production = case.request('GET', root + '/work-orders/report?period=ALL&focus=REWORK&size=1', 'a_operator')
    usage_path = root + '/claims/usage?releaseId=' + fixtures['releasePath'].split('/')[-1]
    usage = case.request('GET', usage_path, 'a_operator')
    feedback = case.request('GET', root + '/feedback/report?period=30', 'a_operator')
    # 真值由固定工作流决定，不能用待检验的响应推算分母。
    checks = [
        ('coverage_rate', metrics['coverage'], 3, 3, 100),
        ('readiness_rate', metrics['readiness'], 3, 3, 100),
        ('gap_items', metrics['gapItems'], 0, None, 0),
        ('gap_units', metrics['gapUnits'], 0, None, 0),
        ('delivery_ontime', production['delivery'], 1, 1, 100),
        ('first_pass', production['firstPass'], 0, 1, 0),
        ('rework_mean', production['rework'], 1, 1, 1),
        ('claim_rate', usage['claimRate'], 1, 1, 100),
        ('use_rate', usage['useRate'], 1, 1, 100),
        ('feedback_closed', feedback['closedRate'], 0, 1, 0),
    ]
    for key, metric, numerator, denominator, value in checks:
        case.check(metric['key'] == 'core.' + key and metric['version'] == 1
                   and metric['numerator'] == numerator and metric.get('denominator') == denominator
                   and metric['value'] == value and not metric.get('reason'), '指标错误 ' + key)
    baseline = metrics['all']
    case.check(baseline['onTime']['key'] == 'core.ontime_rate' and baseline['onTime']['reason'] == 'NOT_DUE'
               and 'value' not in baseline['onTime'] and baseline['upcoming'] == 2, '未到截止的基线不得计为零分')
    case.check(usage['downloaded'] == 1 and usage['complete'] == 0 and usage['allConfirmed'] == 0,
               '一个人使用过单项不代表整包都已使用')
    case.check(len(usage['items']) == 3 and sum(row['confirmed'] == 0 for row in usage['items']) == 2,
               '必须保留两个从未确认的清单项')
    case.check(usage['revisionId'] == case.request('GET', fixtures['releasePath'], 'a_operator')['revision']['id'],
               '使用统计必须来自对应清单修订')
    case.check(not production['restricted'] and production['byType'][0]['typeCode'] == 'case'
               and production['evidence']['items'][0]['id'] == order['id'], '退回排名和任务证据须定位到原任务')
    case.check(case.request('GET', root + '/work-orders/report?period=ALL', 'a_reviewer')['restricted'],
               '审核人只能查看本人可见范围')
    for actor in ['a_consumer', 'a_admin', 'b_operator', 'a_producer']:
        case.request('GET', root + '/work-orders/report', actor, expected=403)
        case.request('GET', usage_path, actor, expected=403)
    case.request('GET', root + '/feedback/report', 'b_operator', expected=403)
    case.check(case.request('GET', root + '/feedback/report', 'a_consumer')['personal'], '使用者只统计自己登记的反馈')
    print('十项固定数值、未到截止、原始证据、整包差异与权限检查通过。')


def main():
    """启动临时数据库与本地 API，退出后销毁本次测试空间和文件。"""
    jar = ROOT / 'server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar'
    with tempfile.TemporaryDirectory(prefix='content-metrics-') as temp, postgres('metrics') as (_, port):
        folder = Path(temp)
        with api(jar, port, folder / 'files', folder / 'api.log') as base:
            case = Scenario(base, {'assertions': 0, 'requests': [], 'stages': []})
            check_metrics(case)
            print('指标专项验收通过，共', case.report['assertions'], '项断言。')


if __name__ == '__main__':
    main()
