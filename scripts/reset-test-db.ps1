param(
    [switch]$DropVolumes
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

if ($env:CONFIRM_RESET -ne 'YES') {
    throw "Refusing to reset the database. Set `$env:CONFIRM_RESET = 'YES'` and run again."
}

Set-Location $root
$dbUser = if ($env:POSTGRES_USER) { $env:POSTGRES_USER } else { 'content_ai_ops' }
$dbName = if ($env:POSTGRES_DB) { $env:POSTGRES_DB } else { 'content_ai_ops' }

if ($DropVolumes) {
    docker compose down -v
    docker compose up -d postgres
} else {
    docker compose up -d postgres
}

$ready = $false
for ($i = 0; $i -lt 30; $i++) {
    try {
        docker compose exec -T postgres pg_isready -U $dbUser -d $dbName | Out-Null
        $ready = $true
        break
    } catch {
        Start-Sleep -Seconds 2
    }
}

if (-not $ready) {
    throw 'PostgreSQL did not become ready in time.'
}

docker compose exec -T postgres psql -U $dbUser -d $dbName -v ON_ERROR_STOP=1 -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;"
docker compose up -d api
Write-Host 'Test database reset complete. Flyway will apply the baseline migration when the API starts.'

