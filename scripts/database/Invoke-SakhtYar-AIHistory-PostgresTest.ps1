[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)][string]$RepoRoot
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

function Invoke-Docker {
    param([string[]]$Arguments)
    & docker @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Docker command failed: docker $($Arguments -join ' ')" }
}

$root = (Resolve-Path -LiteralPath $RepoRoot).Path
$migration = Join-Path $root 'backend\app\src\main\resources\db\migration\V77__ai_interaction_history.sql'
$testSql = Join-Path $root 'tests\database\ai_interaction_history_phase2.sql'
foreach ($path in @($migration, $testSql)) {
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Required test file missing: $path" }
}

$name = 'sakhtyar-ai-history-' + [guid]::NewGuid().ToString('N').Substring(0,12)
$created = $false
try {
    Invoke-Docker @('run','--detach','--name',$name,'--env','POSTGRES_PASSWORD=phase2-test-only','--env','POSTGRES_DB=sakhtyar_test','postgres:17-alpine') | Out-Null
    $created = $true
    $ready = $false
    for ($i=0; $i -lt 60; $i++) {
        & docker exec $name pg_isready -U postgres -d sakhtyar_test *> $null
        if ($LASTEXITCODE -eq 0) { $ready = $true; break }
        Start-Sleep -Seconds 1
    }
    if (-not $ready) { throw 'Disposable PostgreSQL 17 did not become ready within 60 seconds.' }

    Get-Content -LiteralPath $migration -Raw | & docker exec -i $name psql -X -q -v ON_ERROR_STOP=1 -U postgres -d sakhtyar_test
    if ($LASTEXITCODE -ne 0) { throw 'V77 migration failed in disposable PostgreSQL.' }
    Get-Content -LiteralPath $testSql -Raw | & docker exec -i $name psql -X -q -v ON_ERROR_STOP=1 -U postgres -d sakhtyar_test
    if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL interaction-history assertions failed.' }
    Write-Host '[PASS] V77 schema and PostgreSQL 17 integration assertions.' -ForegroundColor Green
}
finally {
    if ($created) {
        & docker rm -f $name *> $null
        if ($LASTEXITCODE -ne 0) { Write-Warning "Could not remove disposable container $name; remove it manually." }
    }
}
