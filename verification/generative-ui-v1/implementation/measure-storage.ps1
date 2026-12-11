param([string]$OutputDirectory = (Join-Path $PSScriptRoot ("storage-cost-" + (Get-Date -Format 'yyyyMMdd-HHmmss'))))
$ErrorActionPreference = 'Stop'
$taskRoot = (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path
$taskOutput = [IO.Path]::GetFullPath($OutputDirectory)
if (Test-Path -LiteralPath $taskOutput) { throw '输出目录已存在；请选择新目录以保留历史证据。' }
New-Item -ItemType Directory -Path $taskOutput | Out-Null
Push-Location (Join-Path $taskRoot 'ag-ui')
try {
    & mvn -B -ntp '-Dtest=HtmlArtifactStorageCostTest' test *> (Join-Path $taskOutput 'maven.log')
    if ($LASTEXITCODE -ne 0) { throw '成本测量失败；见本次maven.log。' }
    Copy-Item -LiteralPath 'target/html-artifact-storage-cost.json' -Destination (Join-Path $taskOutput 'storage-cost.json')
} finally { Pop-Location }
Write-Output $taskOutput
