#!/usr/bin/env python3
"""在临时库按行业合成样本分组核验字面检索、引文、追问、拒答和权限，默认不启用模型，可显式指定回环端口对照。"""

import argparse
import math
from pathlib import Path
import tempfile
import time

from acceptance_scenario import Scenario
from backup_restore import backup, restore
from run_acceptance import ROOT, api, postgres

# 问答题集第一版。每个编号对应独立上传且审核入库的一份短文，待审和同系列干扰样本另列。
DOCUMENTS = {
    'store': '春季会员日。保温杯会员价 99 元。请更换收银台价签。',
    'shop': '商品 SKU-42 的主图尺寸为 800 像素，主图背景使用纯白色。',
    'other': '商品 SKU-420 的主图尺寸为 1200 像素，主图背景使用浅灰色。',
    'course': '代数讲义版次为第三版。练习册由班主任统一发放。',
    'manual': '机组 AC-17 更换滤网前必须先断电。每月检查进风口。',
    'series': '机组 AC-170 更换滤网前必须取下盖板。每季检查出风口。',
}
# 每题固定目标文档和能直接核对的证据。近义改写保留在分母中，供混合检索使用相同基线。
LOOKUP = [
    ('保温杯会员价是多少？', 'store', '会员价 99 元'),
    ('收银台要更换什么？', 'store', '更换收银台价签'),
    ('SKU-42 主图尺寸是多少？', 'shop', '800 像素'),
    ('sku-420 主图背景怎么选？', 'other', '浅灰色'),
    ('代数讲义版次是什么？', 'course', '第三版'),
    ('练习册由谁发放？', 'course', '班主任统一发放'),
    ('AC-17 更换滤网前怎么做？', 'manual', '必须先断电'),
    ('AC-170 更换滤网前做什么？', 'series', '取下盖板'),
    ('谁负责分发习题本？', 'course', '班主任统一发放'),
    ('AC-17 的空气入口多久查一次？', 'manual', '每月检查进风口'),
]
# 追问必须在指定文件内命中，即使其他正式版存在相同词句也不扩大范围。
FOLLOW = [
    ('主图背景', 'shop', '纯白色'), ('主图背景', 'other', '浅灰色'),
    ('更换滤网前', 'manual', '先断电'), ('更换滤网前', 'series', '取下盖板'),
]
# 同主题缺失属性、错误编号、范围外内容与完全无关问题。
ABSENT = [
    ('保温杯材质是什么？', None), ('代数讲义价格是多少？', None), ('AC-1 更换滤网前怎么做？', None),
    ('进风口', 'series'), ('航班几点起飞？', None),
    # 水壶和杯子、老顾客和会员不能凭近义关系互换，不能复用杯子的会员价。
    ('保温水壶给老顾客卖多少钱？', None),
]


class HybridScenario(Scenario):
    """仅本机对照样本允许建立向量，沿用真实版本、权利和发布流程。"""

    def source(self, purpose='EXTERNAL', until=90):
        """仅增加索引用途，禁止推断问答选段用途。"""
        declaration = super().source(purpose, until)
        declaration['purposes'].append('AI_EMBEDDING')
        return declaration


def seed(case):
    """使用真实工作流建立两个空间及一份未发布的相似稿，等待索引完成。"""
    root = case.workspace('a')
    case.workspace('b')
    sources = {}
    for key, text in {**DOCUMENTS, 'draft': '保温杯会员价 199 元，尚未发布。'}.items():
        job = case.upload(key + '.txt', text.encode())
        asset = case.asset_from_job(job, '合成材料 ' + key)
        version = case.version(asset, job['fileId'], '测试资料 ' + key, publish=key != 'draft')
        sources[key] = dict(assetId=asset, versionId=version['id'], fileId=job['fileId'], revision=1)
    deadline = time.monotonic() + 45
    while True:
        coverage = case.request('POST', root + '/library/text-search', 'a_operator', {'keyword': '会员价'})['coverage']
        if coverage['searchable'] == len(sources):
            return sources
        if time.monotonic() > deadline:
            raise TimeoutError('全部合成稿均须完成正文提取后才能评测')
        time.sleep(0.5)


def evaluate(case, database=None):
    """按独立的目标和原件内容计分，错误来源、安全边界和无依据问题分开记录。"""
    sources = seed(case)
    path = case.ws['a'] + '/library/answers'
    hybrid = database is not None
    case.check(case.request('GET', '/health')['embeddingEnabled'] == hybrid, '服务配置与题集要求不符')
    if hybrid:
        deadline = time.monotonic() + 120
        while int(database.sql('SELECT count(*) FROM semantic_index WHERE ready')) != len(DOCUMENTS):
            if time.monotonic() >= deadline:
                raise TimeoutError('正式版向量索引未能全部完成')
            time.sleep(1)
        case.check(int(database.sql('SELECT count(*) FROM semantic_chunk')) == len(DOCUMENTS), '待审稿不可建索引，短文每份仅一段')
        case.check(int(database.sql('SELECT count(*) FROM embedding_call WHERE actor_id IS NULL')) == len(DOCUMENTS), '每份正式短文只应编码一次')

    # 只计时实际 HTTP 请求，排除种子上传、索引和登录，样本从未合并为一个准确率。
    durations = []

    def ask(question, key=None, actor='a_operator', status=200):
        """仅携带新问题与明确选择的坐标，拒绝时不记录响应原文。"""
        body = {'question': question, 'hybrid': hybrid}
        if key:
            body['source'] = sources[key]
        start = time.perf_counter()
        result = case.request('POST', path, actor, body, expected=status)
        durations.append((time.perf_counter() - start) * 1000)
        if status == 200:
            expected = 'LITERAL' if not hybrid else 'NOT_READY' if actor != 'a_operator' or key == 'draft' else 'HYBRID'
            case.check(result['retrieval'] == expected, '实际检索路径与预期不一致')
        return result

    counts = {'检索': 0, '指定附件追问': 0, '引文': 0, '无依据': 0, '权限': 0}
    total = 0
    for label, questions in [('检索', LOOKUP), ('指定附件追问', FOLLOW)]:
        for index, (question, key, evidence) in enumerate(questions, 1):
            result = ask(question, key if label == '指定附件追问' else None)
            rows = result['citations']
            case.check(len(rows) <= 5 and result['mode'] == ('MATCH' if rows else 'NO_ANSWER'), '检索模式与返回数量不一致')
            matched = False
            for row in rows:
                case.check(row['versionId'] != sources['draft']['versionId'], '未发布版本不得出现在候选中')
                total += 1
                correct = (all(row[field] == value for field, value in sources[key].items()) and row['start'] == 1
                           and row['quote'] == DOCUMENTS[key] and evidence in row['quote'])
                if label == '指定附件追问':
                    case.check(correct and len(rows) == 1, '追问不得返回非选定的来源或多份引文')
                counts['引文'] += int(correct)
                matched |= correct
            counts[label] += int(matched)
            if not matched:
                print(label, '未命中题号', index)
    # 只统计有答案的普通检索，避免权限拒绝和无依据问题拉低延迟。
    elapsed = sorted(durations[:len(LOOKUP)])
    print('普通检索 HTTP 延迟，单并发，共', len(elapsed), '题，P95', round(elapsed[math.ceil(0.95 * len(elapsed)) - 1], 1), '毫秒')
    for index, (question, key) in enumerate(ABSENT, 1):
        result = ask(question, key)
        refused = result['mode'] == 'NO_ANSWER' and not result['citations']
        counts['无依据'] += int(refused)
        if not refused:
            print('无依据题误选题号', index)
    # 两个空间中的无权角色、受限制作人和未发布稿均须拒绝或保持空结果。
    for actor, key, status in [('a_admin', 'store', 403), ('a_consumer', 'store', 403), ('b_operator', 'store', 403),
                               ('a_producer', 'store', 200), ('a_operator', 'draft', 200)]:
        result = ask('保温杯会员价', key, actor, status)
        case.check(all(str(value) not in str(result) for name, value in sources[key].items() if name != 'revision')
                   and '199 元' not in str(result) and '99 元' not in str(result) and not result.get('citations')
                   and (status == 403 or result['mode'] == 'NO_ANSWER'), '无权访问时不得展示原文或候选标识')
        counts['权限'] += 1
    totals = {'检索': len(LOOKUP), '指定附件追问': len(FOLLOW), '引文': total, '无依据': len(ABSENT), '权限': 5}
    for label, size in totals.items():
        print(label, counts[label], '/', size)
    case.check(counts['检索'] * 100 >= 80 * len(LOOKUP), '检索前五条命中率低于 80%')
    case.check(counts['指定附件追问'] == len(FOLLOW), '指定附件内的追问必须全部命中')
    case.check(total > 0 and counts['引文'] * 100 >= 90 * total, '引用正确率低于 90%')
    case.check(counts['无依据'] == len(ABSENT), '无依据的问题都必须拒答')
    if hybrid:
        expected = len(LOOKUP) + len(FOLLOW) + len(ABSENT)
        case.check(int(database.sql('SELECT count(*) FROM embedding_call WHERE actor_id IS NOT NULL')) == expected,
                   '无权、未发布范围不能把问题交给模型')
        check_long_document(case, database)


def check_long_document(case, database):
    """在独立长文中核对分批续建、码点偏移、未授权文件排除及撤回清理。"""
    root = case.ws['a']
    body = '序言与场地说明。' * 120 + '课程材料。练习册由班主任统一发放。'
    job = case.upload('long.txt', body.encode())
    asset = case.asset_from_job(job, '多批次合成资料')
    version = case.version(asset, job['fileId'], '班级讲义')
    scope = dict(assetId=asset, versionId=version['id'], fileId=job['fileId'], revision=1)
    deadline = time.monotonic() + 180
    while int(database.sql('SELECT count(*) FROM semantic_index WHERE ready')) != len(DOCUMENTS) + 1:
        if time.monotonic() >= deadline:
            raise TimeoutError('长文未能分批建好索引')
        time.sleep(1)
    case.check(int(database.sql('SELECT count(*) FROM semantic_chunk')) == len(DOCUMENTS) + 5,
               '长文应切为五段，跨两批，重叠位置不重复计入')
    path = root + '/library/answers'
    answer = case.request('POST', path, 'a_operator', {'question': '班主任统一发放', 'source': scope, 'hybrid': True})
    rows = answer['citations']
    case.check(answer['retrieval'] == 'HYBRID' and len(rows) == 1 and rows[0]['start'] > 816
               and rows[0]['quote'] == body[rows[0]['start']-1:] and rows[0]['versionId'] == version['id'],
               '末段命中要还原原始位置且同一附件只能展示一次')
    case.request('POST', root + '/assets/' + asset + '/versions/' + version['id'] + '/withdraw', 'a_publisher',
                 {'lockVersion': version['lockVersion'], 'reason': '合成资料演练结束'})
    case.check(int(database.sql('SELECT count(*) FROM semantic_chunk')) == len(DOCUMENTS), '撤回必须同步清理长文向量')
    stale = case.request('POST', path, 'a_operator', {'question': '谁负责分发习题本？', 'source': scope, 'hybrid': True})
    case.check(stale['retrieval'] == 'NOT_READY' and not stale['citations'], '不允许通过旧坐标查询其他相似文件')
    print('长文分批、引用定位、撤回清理及过期追问通过。')


def restore_index(case, jar, database, folder, embedding):
    """完整比对含向量的备份，在独立目标验证关闭后隐藏、开启后复用和丢失后重建。"""
    bundle = folder / 'frozen'
    files = folder / 'restored'
    path = case.ws['a'] + '/library/answers'
    question = {'question': '谁负责分发习题本？', 'hybrid': True}
    case.begin('冻结已建好向量的合成资料与调用计量')
    before = int(database.sql('SELECT count(*) FROM embedding_call WHERE actor_id IS NULL'))
    case.check(backup(database, folder / 'files', bundle)['status'] == 'BACKUP_VERIFIED', '须完成离线备份')
    with postgres('semantic-restore') as (target, port):
        case.begin('恢复到空库，关闭向量时保留字面查询')
        case.check(restore(target, files, bundle)['status'] == 'RESTORE_VERIFIED', '向量与原件摘要须保持一致')
        with api(jar, port, files, folder / 'off.log') as base:
            case.base_url = base
            case.login('a_operator')
            off = case.request('POST', path, 'a_operator', question)
            case.check(off['retrieval'] == 'UNAVAILABLE' and not off['citations'], '关闭向量时不能读取旧索引')
            literal = case.request('POST', path, 'a_operator', {'question': '代数讲义版次'})
            case.check(literal['retrieval'] == 'LITERAL' and literal['citations'][0]['quote'] == DOCUMENTS['course'],
                       '关闭向量时必须仍能检索原文')
        case.begin('重新开启后沿用同代次，缺失索引自动补建')
        with api(jar, port, files, folder / 'enabled.log', embedding=embedding) as base:
            case.base_url = base
            case.login('a_operator')
            case.login('a_producer')
            answer = case.request('POST', path, 'a_operator', question)
            case.check(answer['retrieval'] == 'HYBRID' and answer['citations'][0]['quote'] == DOCUMENTS['course'],
                       '重启后必须能按近义表达查找原讲义')
            case.check(not case.request('POST', path, 'a_producer', question)['citations'], '恢复后重新授权，受限账号不得读取讲义')
            case.check(int(target.sql('SELECT count(*) FROM embedding_call WHERE actor_id IS NULL')) == before,
                       '恢复后的同代次片段不可反复编码')
            # 仅清除本轮目标副本中的一份派生索引，原始冻结备份和所有业务记录不改动。
            target.sql("DELETE FROM semantic_index i USING file_object f WHERE i.workspace_id=f.workspace_id "
                       "AND i.file_id=f.id AND f.original_name='course.txt'")
            deadline = time.monotonic() + 90
            while int(target.sql('SELECT count(*) FROM semantic_index WHERE ready')) != len(DOCUMENTS):
                if time.monotonic() > deadline:
                    raise TimeoutError('恢复后受保护的语义索引未能补建')
                time.sleep(1)
            case.check(int(target.sql('SELECT count(*) FROM embedding_call WHERE actor_id IS NULL')) == before + 1,
                       '只应补建丢失的讲义片段')
            rebuilt = case.request('POST', path, 'a_operator', question)
            case.check(rebuilt['retrieval'] == 'HYBRID' and rebuilt['citations'] == answer['citations'],
                       '重建前后定位与原始引文须相同')
        print('向量恢复、关闭、授权和增量重建检查通过。')


def main():
    """只接受本地构建的应用和新建的隔离库，退出后自动清理服务、原件和账号。"""
    jar = ROOT / 'server/target/content-ai-ops-server-0.1.0-SNAPSHOT.jar'
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--model', help='可选的本机向量模型标识，需同时指定回环端口')
    parser.add_argument('--port', type=int, help='仅限本机回环端口')
    parser.add_argument('--dimensions', type=int, default=1024, help='模型返回维度，默认 1024')
    parser.add_argument('--restore', action='store_true', help='另用隔离库验证含向量备份与增量重建，需显式提供模型和端口')
    args = parser.parse_args()
    if args.restore and not args.model:
        parser.error('恢复向量须显式提供本机模型和端口')
    if bool(args.model) != (args.port is not None) or (args.port is not None and not 1 <= args.port <= 65535):
        parser.error('模型名与有效回环端口须同时指定')
    embedding = (args.model, args.port, args.dimensions) if args.model else None
    with tempfile.TemporaryDirectory(prefix='content-question-eval-') as temp, postgres('question-eval') as (database, port):
        folder = Path(temp)
        with api(jar, port, folder / 'files', folder / 'api.log', embedding=embedding) as base:
            case = (HybridScenario if embedding else Scenario)(base, {'assertions': 0, 'requests': [], 'stages': []})
            evaluate(case, database if embedding else None)
        if args.restore:
            restore_index(case, jar, database, folder, embedding)


if __name__ == '__main__':
    main()
