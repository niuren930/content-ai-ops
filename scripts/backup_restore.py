#!/usr/bin/env python3
"""离线管理备份：数据库自定义转储、全部对象字节与独立核对清单；仅恢复到空目标。"""

import argparse
import contextlib
import datetime
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import select
import shutil
import subprocess
import sys
import tempfile

# 清单格式版本与固定文件名，不能将业务导出摘要当作完整备份。
FORMAT_VERSION = 1
MANIFEST = "manifest.json"
DUMP = "database.dump"
OBJECTS = "objects"


class BackupError(RuntimeError):
    """表示前置条件、完整性或目标核对失败；失败不输出成功回执。"""


def digest(path):
    """流式计算普通文件的 SHA-256，避免将大文件整体载入内存。"""
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def write_json(path, value):
    """保存中文可读的管理清单，不包含数据库连接密码或登录令牌。"""
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    path.chmod(0o600)


def safe_path(root, key):
    """拒绝绝对路径、反斜杠、空段和路径穿越；对象键只能位于指定目录内部。"""
    if not isinstance(key, str) or not key or "\\" in key or "\x00" in key:
        raise BackupError("对象路径格式不合法")
    parts = key.split("/")
    if PurePosixPath(key).is_absolute() or any(part in ("", ".", "..") for part in parts):
        raise BackupError("对象路径越出备份目录")
    path = root.joinpath(*parts)
    reject_symlinks(path)
    return path


def reject_symlinks(path):
    """检查路径本身及父目录，不允许通过符号链接读取或写入目录外的数据。"""
    for part in (path, *path.parents):
        if part.is_symlink():
            raise BackupError("备份与恢复路径不允许符号链接")


def require_reconciled(root):
    """拒绝尚未完成启动对账的清理目录，保留原件和待核对副本。"""
    journal = root / ".pending-purge"
    reject_symlinks(journal)
    if journal.exists() and (not journal.is_dir() or any(journal.iterdir())):
        raise BackupError("存在未对账的清理目录，请先在隔离实例完成启动对账")


def inventory(root):
    """盘点全部普通文件，包括归档和孤立字节；拒绝链接、套接字及其他特殊文件。"""
    reject_symlinks(root)
    if not root.is_dir():
        raise BackupError("文件存储根目录不存在或不是目录")
    require_reconciled(root)
    result = {}
    for path in sorted(root.rglob("*")):
        reject_symlinks(path)
        if path.is_dir():
            continue
        if not path.is_file():
            raise BackupError("文件存储包含非普通文件")
        result[path.relative_to(root).as_posix()] = {"sizeBytes": path.stat().st_size, "sha256": digest(path)}
    return result


def copy_summary(stream):
    """逐块处理 PostgreSQL COPY 原始字节，行内换行由 COPY 转义，保留既有清单的摘要和行数。"""
    checksum = hashlib.sha256()
    rows = 0
    while block := stream.read(1024 * 1024):
        checksum.update(block)
        rows += block.count(b"\n")
    return {"rows": rows, "sha256": checksum.hexdigest()}


def quote_identifier(value):
    """只引用数据库目录返回的标识符，正确处理引号而不拼接外部 SQL。"""
    return '"' + value.replace('"', '""') + '"'


class Database:
    """复用指定 PostgreSQL 容器内的客户端，不接触其他容器，也不在命令行传递密码。"""

    def __init__(self, container, database, user):
        """固定一个明确指定的数据库目标；无自动回落到默认业务库的行为。"""
        if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]*", container):
            raise BackupError("PostgreSQL 容器名不合法")
        self.container = container
        self.database = database
        self.user = user

    def command(self, program, *arguments):
        """客户端统一采用 UTC 和 ISO 表示，保证恢复前后的行摘要可比较。"""
        return ["docker", "exec", "-i", "-e", "PGOPTIONS=-c timezone=UTC -c datestyle=ISO,YMD -c intervalstyle=iso_8601",
                self.container, program, "-U", self.user, "-d", self.database, *arguments]

    def run(self, program, *arguments, data=None, output=None):
        """以参数数组运行客户端，失败保留错误但不打印数据库正文或凭证。"""
        result = subprocess.run(self.command(program, *arguments), input=data,
                                stdout=output if output is not None else subprocess.PIPE, stderr=subprocess.PIPE)
        if result.returncode:
            raise BackupError(f"{program} 执行失败：{result.stderr.decode(errors='replace').strip()}")
        return result.stdout

    def sql(self, query):
        """执行失败即终止的单次 SQL，并返回去除行尾空白的文本结果。"""
        return self.run("psql", "-X", "-qAt", "-v", "ON_ERROR_STOP=1", data=query.encode()).decode().strip()

    def tables(self):
        """只管理公共应用模式，拒绝未纳入备份契约的额外业务模式。"""
        extra = self.sql("SELECT count(*) FROM pg_namespace WHERE nspname NOT IN ('public','information_schema') AND nspname !~ '^pg_'")
        if extra != "0":
            raise BackupError("存在 public 以外的用户模式，不能按当前备份契约处理")
        return json.loads(self.sql("SELECT COALESCE(json_agg(tablename ORDER BY tablename),'[]') FROM pg_tables WHERE schemaname='public'"))

    def require_empty(self):
        """空目标还必须没有视图、序列、函数或自定义类型，不能只检查业务表。"""
        self.tables()
        objects = self.sql("SELECT (SELECT count(*) FROM pg_class WHERE relnamespace='public'::regnamespace) + (SELECT count(*) FROM pg_proc WHERE pronamespace='public'::regnamespace) + (SELECT count(*) FROM pg_type WHERE typnamespace='public'::regnamespace)")
        if objects != "0":
            raise BackupError("目标数据库必须为空；本工具不会覆盖已有对象")

    def table_summary(self, table):
        """只流式读取排序后的行，客户端异常退出时整份摘要作废，不输出底层行数据。"""
        name = "public." + quote_identifier(table)
        query = f'COPY (SELECT to_jsonb(t)::text FROM {name} t ORDER BY to_jsonb(t)::text COLLATE "C") TO STDOUT;'
        command = self.command("psql", "-X", "-qAt", "-v", "ON_ERROR_STOP=1", "-c", query)
        with subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                              stderr=subprocess.DEVNULL) as process:
            result = copy_summary(process.stdout)
            if process.wait() != 0:
                raise BackupError("数据表摘要读取失败，拒绝不完整的核对结果")
        return result

    def snapshot(self):
        """核对全部表的行数和稳定行摘要，同时记录迁移及按空间的业务数量。"""
        tables = self.tables()
        if "flyway_schema_history" not in tables or "file_object" not in tables:
            raise BackupError("源库缺少平台迁移或文件表，不能认定为完整业务库")
        result = {table: self.table_summary(table) for table in tables}
        workspaces = {}
        columns = json.loads(self.sql("SELECT COALESCE(json_agg(table_name),'[]') FROM information_schema.columns WHERE table_schema='public' AND column_name='workspace_id'"))
        for table in sorted(columns):
            # 登录等全局审计没有 workspace_id，必须显式保留 null 分组，不能当作 JSON 对象键或遗漏。
            workspaces[table] = json.loads(self.sql(
                f"SELECT COALESCE(json_agg(json_build_object('workspaceId',workspace_id,'rows',n) ORDER BY workspace_id NULLS FIRST),'[]') FROM (SELECT workspace_id,count(*) n FROM public.{quote_identifier(table)} GROUP BY workspace_id) t"))
        migrations = json.loads(self.sql("SELECT json_agg(t ORDER BY installed_rank) FROM (SELECT installed_rank,version,script,checksum,success FROM flyway_schema_history) t"))
        return {"serverMajor": int(self.sql("SHOW server_version_num")) // 10000,
                "tables": result, "workspaceCounts": workspaces, "migrations": migrations}

    def registered_files(self):
        """恢复核对包含所有空间及归档对象，物理删除墓碑不要求存在字节。"""
        return json.loads(self.sql("SELECT COALESCE(json_agg(t),'[]') FROM (SELECT id,workspace_id,object_key,sha256,size_bytes,lifecycle_status FROM file_object ORDER BY workspace_id,id) t"))

    @contextlib.contextmanager
    def offline(self, allow_empty=False):
        """拒绝其他客户端并持有共享表锁至文件核对完成，阻止后来的写入与清理。"""
        tables = self.tables()
        if not tables and not allow_empty:
            raise BackupError("源数据库为空")
        lock = ",".join("public." + quote_identifier(table) for table in tables)
        statement = "BEGIN; SET LOCAL lock_timeout='5s';\n"
        statement += "DO $$ BEGIN IF EXISTS (SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND pid<>pg_backend_pid() AND backend_type='client backend') THEN RAISE EXCEPTION '必须先停止全部 API、Worker 和其他数据库客户端'; END IF; END $$;\n"
        if lock:
            statement += f"LOCK TABLE {lock} IN SHARE MODE;\n"
        statement += "SELECT 'CONTENT_AI_OPS_BACKUP_READY';\n"
        process = subprocess.Popen(self.command("psql", "-X", "-qAt", "-v", "ON_ERROR_STOP=1"),
                                   stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        try:
            process.stdin.write(statement.encode())
            process.stdin.flush()
            if not select.select([process.stdout], [], [], 15)[0]:
                raise BackupError("离线检查或数据库加锁超过十五秒")
            if process.stdout.readline().strip() != b"CONTENT_AI_OPS_BACKUP_READY":
                raise BackupError("离线检查失败；请停止全部 API、Worker 和数据库客户端后再试")
            yield
            if process.poll() is not None:
                raise BackupError("数据库保护连接异常结束，本次结果无效")
        finally:
            if process.poll() is None:
                try:
                    process.communicate(b"ROLLBACK;\n\\q\n", timeout=15)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.communicate()


def check_registered(records, objects):
    """逐条将数据库对象键与实际字节核对，不能只比较文件总数。"""
    for record in records:
        key = record["object_key"]
        safe_path(Path("objects"), key)
        if record["lifecycle_status"] == "DELETED":
            if key in objects:
                raise BackupError("已物理清理的墓碑仍存在字节")
            continue
        expected = {"sizeBytes": record["size_bytes"], "sha256": record["sha256"]}
        if objects.get(key) != expected:
            raise BackupError(f"文件摘要或大小不一致：fileId={record['id']}，workspaceId={record['workspace_id']}")


def validate_bundle(bundle):
    """恢复前验证完整文件集合、数据库转储摘要及清单格式，损坏备份不得触碰目标。"""
    reject_symlinks(bundle)
    if not bundle.is_dir():
        raise BackupError("备份目录不存在")
    reject_symlinks(bundle / MANIFEST)
    if not (bundle / MANIFEST).is_file():
        raise BackupError("备份清单必须是普通文件")
    manifest = json.loads((bundle / MANIFEST).read_text(encoding="utf-8"))
    if manifest.get("formatVersion") != FORMAT_VERSION:
        raise BackupError("不支持的备份清单版本")
    if set(path.name for path in bundle.iterdir()) != {MANIFEST, DUMP, OBJECTS}:
        raise BackupError("备份文件集合不完整或包含未声明文件")
    reject_symlinks(bundle / DUMP)
    if not (bundle / DUMP).is_file() or digest(bundle / DUMP) != manifest["dump"]["sha256"] or (bundle / DUMP).stat().st_size != manifest["dump"]["sizeBytes"]:
        raise BackupError("数据库转储已损坏")
    for key in manifest["objects"]:
        safe_path(bundle / OBJECTS, key)
    objects = inventory(bundle / OBJECTS)
    if objects != manifest["objects"]:
        raise BackupError("备份对象文件缺失、多出或摘要不一致")
    check_registered(manifest["registeredFiles"], objects)
    return manifest


def backup(database, storage, destination):
    """在同一离线保护区间内转储、复制与核对；最后原子发布备份目录。"""
    reject_symlinks(destination)
    reject_symlinks(storage)
    if destination.exists() or storage == destination or storage in destination.parents:
        raise BackupError("备份目标必须不存在且位于文件存储目录之外")
    require_reconciled(storage)
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".content-ai-ops-backup-", dir=destination.parent) as temporary:
        staging = Path(temporary) / "bundle"
        staging.mkdir(mode=0o700)
        with database.offline():
            before = inventory(storage)
            snapshot = database.snapshot()
            records = database.registered_files()
            check_registered(records, before)
            with (staging / DUMP).open("wb") as stream:
                database.run("pg_dump", "--format=custom", "--no-owner", "--no-privileges", output=stream)
            shutil.copytree(storage, staging / OBJECTS, symlinks=True)
            if before != inventory(staging / OBJECTS) or before != inventory(storage):
                raise BackupError("复制期间文件发生变化，备份未发布")
            manifest = {"formatVersion": FORMAT_VERSION,
                        "createdAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
                        "database": snapshot, "registeredFiles": records, "objects": before,
                        "dump": {"sha256": digest(staging / DUMP), "sizeBytes": (staging / DUMP).stat().st_size}}
            write_json(staging / MANIFEST, manifest)
            validate_bundle(staging)
        staging.rename(destination)
    return {"status": "BACKUP_VERIFIED", "tables": len(snapshot["tables"]), "files": len(before)}


def verify(database, storage, bundle):
    """应用重启前精确核对迁移、全部行摘要、空间数量和实际字节。"""
    manifest = validate_bundle(bundle)
    with database.offline():
        if database.snapshot() != manifest["database"]:
            raise BackupError("恢复数据库与清单不一致：迁移、行数、权限或业务行摘要发生变化")
        if database.registered_files() != manifest["registeredFiles"] or inventory(storage) != manifest["objects"]:
            raise BackupError("恢复后的文件登记或物理字节与清单不一致")
    return {"status": "RESTORE_VERIFIED", "tables": len(manifest["database"]["tables"]), "files": len(manifest["objects"])}


def restore(database, storage, bundle):
    """只向空数据库和不存在的文件目录恢复；失败不删除或覆盖任何已有目标。"""
    manifest = validate_bundle(bundle)
    reject_symlinks(storage)
    if storage.exists() or bundle == storage or bundle in storage.parents:
        raise BackupError("恢复文件目标必须不存在且位于备份目录之外")
    database.require_empty()
    if int(database.sql("SHOW server_version_num")) // 10000 != manifest["database"]["serverMajor"]:
        raise BackupError("目标 PostgreSQL 主版本必须与备份一致")
    storage.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".content-ai-ops-restore-", dir=storage.parent) as temporary:
        staged = Path(temporary) / "objects"
        shutil.copytree(bundle / OBJECTS, staged, symlinks=True)
        # 空目标保护连接排除现有客户端；转储以单事务执行，SQL 失败整体回滚。
        with database.offline(allow_empty=True):
            with (bundle / DUMP).open("rb") as stream:
                result = subprocess.run(database.command("pg_restore", "--no-owner", "--no-privileges", "--exit-on-error", "--single-transaction"),
                                        stdin=stream, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
            if result.returncode:
                raise BackupError("数据库恢复失败，单事务已回滚；请核对目标和备份")
        result = verify(database, staged, bundle)
        if storage.exists():
            raise BackupError("恢复过程中目标目录被其他进程创建，拒绝覆盖；目标数据库需人工核对")
        staged.rename(storage)
    return result


def main():
    """管理命令必须明确指定容器、数据库、存储目录与备份目录，禁止隐式覆盖。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("operation", choices=["backup", "restore", "verify"])
    parser.add_argument("--postgres-container", required=True, help="已启动的 PostgreSQL 容器名或 ID")
    parser.add_argument("--database", required=True, help="明确指定源或空目标数据库")
    parser.add_argument("--db-user", required=True, help="容器内可通过本地套接字登录的数据库用户")
    parser.add_argument("--storage-root", required=True, type=Path, help="主机文件存储根目录；恢复目标必须不存在")
    parser.add_argument("--bundle", required=True, type=Path, help="完整备份目录；创建时必须不存在")
    arguments = parser.parse_args()
    previous_umask = os.umask(0o077)
    try:
        database = Database(arguments.postgres_container, arguments.database, arguments.db_user)
        function = {"backup": backup, "restore": restore, "verify": verify}[arguments.operation]
        result = function(database, arguments.storage_root.absolute(), arguments.bundle.absolute())
        print(json.dumps(result, ensure_ascii=False))
        return 0
    except (BackupError, OSError, ValueError, KeyError, TypeError) as error:
        print(f"操作失败：{error}", file=sys.stderr)
        return 1
    finally:
        os.umask(previous_umask)


if __name__ == "__main__":
    sys.exit(main())
