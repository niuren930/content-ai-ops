#!/usr/bin/env bash
set -euo pipefail

if [[ "${CONFIRM_RESET:-}" != "YES" ]]; then
  echo "Refusing to reset the database. Set CONFIRM_RESET=YES and run again." >&2
  exit 1
fi

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [[ "${1:-}" == "--drop-volumes" ]]; then
  docker compose down -v
fi

docker compose up -d postgres
until docker compose exec -T postgres pg_isready -U "${POSTGRES_USER:-content_ai_ops}" -d "${POSTGRES_DB:-content_ai_ops}" >/dev/null 2>&1; do
  sleep 2
done

docker compose exec -T postgres psql -U "${POSTGRES_USER:-content_ai_ops}" -d "${POSTGRES_DB:-content_ai_ops}" -v ON_ERROR_STOP=1 -c 'DROP SCHEMA public CASCADE; CREATE SCHEMA public;'
docker compose up -d api
echo 'Test database reset complete. Flyway will apply the baseline migration when the API starts.'

