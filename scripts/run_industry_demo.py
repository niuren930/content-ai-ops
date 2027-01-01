#!/usr/bin/env python3
"""在本机临时空间体验行业规则，回车后关闭本轮进程、容器并删除合成数据。"""

import argparse
from pathlib import Path
import secrets
import subprocess
import tempfile
import uuid

from package_extension_kit import package
from run_acceptance import ROOT, api, postgres
from run_browser_acceptance import web_server
from run_extension_acceptance import IndustryCase, build


def prepare_regions(case):
    """保留整包领取示例，再创建可对照不同地区缺件与待上架的独立销售计划。"""
    actor = 'a_operator'
    path = case.root + '/plans/' + case.plan('分区域销售资料准备')['id']
    for index, (region, kind, title, quantity) in enumerate([
            ('EAST', 0, '东区产品手册', 1), ('EAST', 1, '东区客户案例', 1),
            ('WEST', 0, '西区产品手册', 1), ('WEST', 1, '西区客户案例', 2)]):
        body = dict(case.requirement, stableKey='region-' + str(index), title=title, typeCode=case.types[kind],
                    matchFields=dict(case.target, region=region), quantity=quantity)
        case.request('POST', path + '/requirements', actor, body, 201)
    plan = case.request('GET', path, actor)
    case.request('POST', path + '/activate', actor, dict(lockVersion=plan['lockVersion']))
    result = case.request('POST', path + '/coverage/recalculate', actor, key=str(uuid.uuid4()))
    summary = result['run']['summary']
    case.check([summary[k] for k in ('requiredQuantity', 'eligibleQuantity', 'missingQuantity', 'pendingListingQuantity')] == [5, 3, 2, 3],
               '区域计划应缺两份、待上架三份')
    return plan['id']


def main():
    """单次只装配一个受信示例，使用真实 API 准备核对数据。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('industry', choices=['education', 'sales'], help='选择教育或销售示例')
    args = parser.parse_args()
    source = ROOT / 'server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar'
    if not source.is_file():
        parser.error('请先构建社区服务端包')
    subprocess.run(['npm', 'run', 'build'], cwd=ROOT / 'web', check=True)
    password = secrets.token_urlsafe(18) + 'Aa6!'
    with tempfile.TemporaryDirectory(prefix='industry-demo-') as temp:
        folder = Path(temp)
        kit = folder / 'platform'
        package(source, kit, include_web=True)
        binary = build(folder, kit, args.industry)
        with postgres('industry-demo') as (_, port), api(binary, port, folder / 'files', folder / 'api.log') as base:
            case = IndustryCase(base, {'assertions': 0, 'requests': [], 'stages': []}, password=password)
            if args.industry == 'sales':
                case.sales()
                prepare_regions(case)
            else:
                case.education()
            with web_server(base, folder) as url:
                print('本机合成演示', url, '·', case.key)
                print('管理员 qa_a_admin，运营 qa_a_operator，领取人 qa_a_consumer')
                print('本轮口令', password)
                print('管理员打开「系统设置 → 行业能力」，运营打开「内容计划 → 缺口分析」。')
                print('展开「行业统计」核对分组，选择「哪些还缺资料？」或「哪些待上架？」，也可进入报告中心预览。')
                title = '东区手册' if args.industry == 'sales' else '已校对答案'
                print(f'运营打开「内容库 → {title} → 版本、许可与审核」，可查行业检查依据和分阶段必填项。')
                input('按回车结束演示并清理临时资源。')


if __name__ == '__main__':
    main()
