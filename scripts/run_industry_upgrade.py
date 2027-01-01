#!/usr/bin/env python3
"""验证 V42 或 V43 教育项目升级至 V44，先运行原模块二进制，再验证原始证据与行业统计。"""

import argparse
import json
from pathlib import Path
import shutil
import tempfile

from package_extension_kit import digest
from run_acceptance import api, postgres
from run_extension_acceptance import IndustryCase


# 教育样例的模块键固定，兼容性检查不接受来自请求的类名或地址。
MODULE_JAR = 'lib/education-demo.jar'


def verify_assembly(folder, platform):
    """按本机可信项目锁检查完整装配，拒绝误传同一版本、其他行业或缺少依赖。"""
    lock = json.loads((folder / 'assembly.lock.json').read_text(encoding='utf-8'))
    project = lock['project']
    if project['platform'] != platform or project['sdk_api'] != 1 or project['key'] != 'education-demo':
        raise ValueError('需要指定版本的教育项目装配，平台版本应为 ' + platform)
    actual = {str(path.relative_to(folder)): digest(path) for path in folder.rglob('*')
              if path.is_file() and path != folder / 'assembly.lock.json'}
    if actual != lock['files'] or MODULE_JAR not in actual or 'application.jar' not in actual:
        raise ValueError('项目锁与本地制品不一致')
    return actual[MODULE_JAR]


def exercise(previous, current, work):
    """旧实例与两次候选启动共用本轮空库和新文件卷，绝不改写输入装配。"""
    source = json.loads((previous / 'assembly.lock.json').read_text(encoding='utf-8'))['project']['platform']
    expected = {'0.1.0': '42', '0.1.1': '43'}.get(source)
    if expected is None:
        raise ValueError('来源须为 V42 或 V43 的教育应用')
    original = verify_assembly(previous, source)
    verify_assembly(current, '0.1.2')
    legacy = work / 'legacy'
    shutil.copytree(current, legacy, ignore=shutil.ignore_patterns('assembly.lock.json'))
    shutil.copyfile(previous / MODULE_JAR, legacy / MODULE_JAR)
    if digest(legacy / MODULE_JAR) != original:
        raise ValueError('旧模块字节发生变化')
    with postgres('industry-upgrade') as (database, port):
        files = work / 'files'
        with api(previous / 'application.jar', port, files, work / 'previous.log') as base:
            case = IndustryCase(base, {'assertions': 0, 'requests': [], 'stages': []})
            case.initialize('education')
            if expected == '42':
                job = case.upload('old.txt', b'legacy-example-v42')
                asset = case.asset_from_job(job, '旧版试卷')
                version = case.version(asset, job['fileId'], '旧卷', case.types[0], business_fields=dict(case.target, answers='true'))
                checks = []
            else:
                version = case.publish('旧卷', case.types[0], dict(answers='true'))
                asset = version['assetId']
                checks = case.request('GET', case.root + '/assets/' + asset + '/versions/' + version['id'] + '/quality-checks', 'a_operator')
                case.check(len(checks) == 3, 'V43 必须存在原始的三阶段记录')
            before = case.coverage(1, 0)['run']
        history = 'SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1'
        case.check(database.sql(history) == expected, '实际来源须匹配项目锁的数据库版本')
        path = case.root + '/assets/' + asset + '/versions/' + version['id'] + '/quality-checks'
        for label, app in [('legacy', legacy), ('current', current)]:
            case.begin('V44 加载旧版教育模块' if app == legacy else 'V44 启用联动字段与质量检查')
            with api(app / 'application.jar', port, files, work / (label + '.log')) as base:
                case.base_url = base
                for actor in ('a_operator', 'a_admin', 'a_reviewer', 'a_publisher', 'a_consumer', 'b_operator'):
                    case.login(actor)
                calculated = case.coverage(1, 0)
                old = case.request('GET', case.plan_path + '/coverage/runs/' + before['id'] + '/industry-insights', 'a_operator')
                case.check(old['snapshots'] == [] and old['evidence'] == [], '不得为旧批次补算行业指标')
                case.check(case.request('GET', path, 'a_operator') == checks, '旧卷不得自动补造或改写检查记录')
                if expected == '43' and app == current:
                    case.insights(calculated, [100, 0, 0, 0, 1, 1])
                else:
                    case.check('industrySnapshots' not in calculated['run']['inputWatermark'], '未装配或缺少字段授权时不能推断指标')
                if app == current:
                    case.confirm(case.preview('CONFIGURE', 1, 2))
                    rule = case.request('GET', case.root + '/content-types', 'a_operator')[0]
                    case.check(rule['industry']['epoch'] == 2, '仅已确认的配置才能生成行业表单')
                    update = dict(case.requirement, lockVersion=case.first['lockVersion'], status='ACTIVE', bindingEpoch=2)
                    del update['stableKey']
                    case.request('PATCH', case.plan_path + '/requirements/' + case.first['requirementId'], 'a_operator', update)
                    case.coverage(0, 0, 2)
                    case.publish('新卷', case.types[0], dict(answers='true', proofread='true'))
                    updated = case.coverage(1, 0, 2)
                    case.insights(updated, [100, 0, 0, 0, 1, 1], 2)
                    case.check(case.request('GET', path, 'a_operator') == checks, '新卷检查不改变旧卷历史')
            case.check(database.sql(history) == '44', '目标必须是 V44')
    print('旧模块二进制、原始需求复算及新卷检查通过，共', case.report['assertions'], '项断言。')


def main():
    """仅指定已在本机核准的两份只读装配目录，数据库与文件均为临时数据。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--previous', type=Path, required=True, help='V42 或 V43 教育应用目录')
    parser.add_argument('--current', type=Path, required=True, help='V44 教育应用目录')
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix='industry-upgrade-') as temp:
        exercise(args.previous.resolve(), args.current.resolve(), Path(temp))


if __name__ == '__main__':
    main()
