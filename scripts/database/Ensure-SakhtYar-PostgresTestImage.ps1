[CmdletBinding()]
param([string]$RepoRoot = '', [switch]$Offline)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
if ([string]::IsNullOrWhiteSpace($RepoRoot)) { $RepoRoot = Join-Path $PSScriptRoot '..\..' }
$root = (Resolve-Path -LiteralPath $RepoRoot).ProviderPath
if (-not (Test-Path -LiteralPath (Join-Path $root 'compose.spring-local.yml'))) {
    $root = Join-Path $root 'source'
}
$source = Join-Path $root 'backend\app\src\main\java\com\sakhtyar\bootstrap\PostgresTestImageCache.java'
if (-not (Test-Path -LiteralPath $source -PathType Leaf)) { throw 'Postgres image cache source missing.' }
$java = Get-Command java.exe -CommandType Application -ErrorAction Stop | Select-Object -First 1
$arguments = @($source, $root)
if ($Offline) { $arguments += '--offline' }
& $java.Source @arguments
exit $LASTEXITCODE
