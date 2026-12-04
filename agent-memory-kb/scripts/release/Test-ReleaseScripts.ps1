<#
.SYNOPSIS
    发布脚本的自检：验证发布包的关键约定不被后续改动破坏。

.DESCRIPTION
    这些用例针对**发布包里实际踩过的坑**，每一条都对应一次真实的失败：

    1. start.ps1 / stop.ps1 在发布包里位于**根目录**，在源码树里位于 scripts\release\
       —— 层级不同。若按固定层级推算根目录，在发布包里会指向解压目录的上级。
    2. `java -version` 把版本号写到 **stderr**，在 $ErrorActionPreference='Stop'
       下会被升级成终止性错误 —— "版本检查"本身成了启动失败的原因。
    3. 发布包里**不能含本机凭据**。

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts\release\Test-ReleaseScripts.ps1
#>

[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$ReleaseDir = $ScriptDir
$AppRoot = Split-Path -Parent (Split-Path -Parent $ScriptDir)

$failures = New-Object System.Collections.ArrayList

function Add-Failure {
    param([string]$Message)
    $null = $failures.Add($Message)
    Write-Host "  [FAIL] $Message" -ForegroundColor Red
}

function Assert-True {
    param([bool]$Condition, [string]$Message)
    if ($Condition) {
        Write-Host "  [PASS] $Message" -ForegroundColor Green
    } else {
        Add-Failure $Message
    }
}

Write-Host "=========================================================="
Write-Host " 发布脚本自检"
Write-Host "=========================================================="

# ---------------------------------------------------------- 1. 根目录探测 ----

Write-Host "`n[用例 1] 启停脚本的根目录探测与所在层级解耦"

foreach ($scriptName in @('start.ps1', 'stop.ps1')) {
    $scriptPath = Join-Path $ReleaseDir $scriptName
    if (-not (Test-Path $scriptPath)) {
        Add-Failure "$scriptName 不存在"
        continue
    }

    $content = Get-Content $scriptPath -Raw

    # 关键约定：根目录必须靠"哪个候选目录里有 jar"来判定，
    # 而不是写死父目录的层数。
    $usesJarProbe = $content -match "agent-memory-kb\.jar"
    $hasProbeFunction = $content -match 'function\s+Resolve-AppRoot'

    Assert-True $usesJarProbe "$scriptName 以 jar 存在性作为根目录判据"
    Assert-True $hasProbeFunction "$scriptName 含 Resolve-AppRoot 探测函数"

    # 反模式：写死层级推算（父目录的父目录）在发布包里会指向错误位置。
    $hardCodedParent = $content -match 'Split-Path -Parent \(Split-Path -Parent \$PSScriptRoot\)'
    Assert-True (-not $hardCodedParent) "$scriptName 未写死父目录层级"
}

# ---------------------------------------------------------- 2. stderr 处理 ----

Write-Host "`n[用例 2] java -version 的 stderr 不应导致启动失败"

$startContent = Get-Content (Join-Path $ReleaseDir 'start.ps1') -Raw
$handlesStderr = $startContent -match "ErrorActionPreference\s*=\s*'Continue'"
Assert-True $handlesStderr 'start.ps1 在调用 java -version 时临时关闭了错误升级'

# ---------------------------------------------------------- 3. 凭据不入包 ----

Write-Host "`n[用例 3] 构建脚本不把本机凭据打进发布包"

$buildContent = Get-Content (Join-Path $ReleaseDir 'build-release.ps1') -Raw
$removesCredential = $buildContent -match '\.local-credentials\.ps1'
Assert-True $removesCredential 'build-release.ps1 显式处理 .local-credentials.ps1'

# ---------------------------------------------------------- 4. 脚本语法 ----

Write-Host "`n[用例 4] 三个发布脚本语法可解析"

foreach ($scriptName in @('start.ps1', 'stop.ps1', 'build-release.ps1')) {
    $scriptPath = Join-Path $ReleaseDir $scriptName
    if (-not (Test-Path $scriptPath)) {
        Add-Failure "$scriptName 不存在"
        continue
    }
    $parseErrors = $null
    [System.Management.Automation.Language.Parser]::ParseFile($scriptPath, [ref]$null, [ref]$parseErrors) | Out-Null
    if ($null -ne $parseErrors -and $parseErrors.Count -gt 0) {
        $firstError = $parseErrors[0]
        Add-Failure "$scriptName 语法错误（行 $($firstError.Extent.StartLineNumber)）：$($firstError.Message)"
    } else {
        Write-Host "  [PASS] $scriptName 语法正确" -ForegroundColor Green
    }
}

# ---------------------------------------------------------- 5. 部署说明 ----

Write-Host "`n[用例 5] 部署说明覆盖关键操作"

$deployDoc = Join-Path $ReleaseDir 'README-部署.md'
if (-not (Test-Path $deployDoc)) {
    Add-Failure 'README-部署.md 不存在'
} else {
    $docContent = Get-Content $deployDoc -Raw
    foreach ($requiredTopic in @('start.ps1', 'stop.ps1', 'setup-chroma.ps1', 'DASHSCOPE_API_KEY')) {
        Assert-True ($docContent -match [regex]::Escape($requiredTopic)) "部署说明提到 $requiredTopic"
    }
}

# ------------------------------------------------------------ 汇总 ----

Write-Host ""
Write-Host "=========================================================="
if ($failures.Count -eq 0) {
    Write-Host "[PASS] 发布脚本自检全部通过" -ForegroundColor Green
    exit 0
}

Write-Host "[FAIL] 发布脚本自检失败，共 $($failures.Count) 项：" -ForegroundColor Red
$failures | ForEach-Object { Write-Host "  - $_" }
exit 1
