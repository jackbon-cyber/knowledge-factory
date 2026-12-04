<#
.SYNOPSIS
    构建可交付的发布包（zip）：可执行 jar + 运行脚本 + 源码。

.DESCRIPTION
    产出物结构：
    ```
    agent-memory-kb-<版本号>/
    ├── agent-memory-kb.jar        # 可执行 jar（含前端界面）
    ├── start.ps1 / stop.ps1       # 一键启停
    ├── scripts/                   # ChromaDB 安装与启停
    ├── data/                      # 运行期数据（Chroma 持久化、记忆文件、日志）
    ├── eval/                      # 评测语料，可直接上传体验
    ├── src/                       # 后端源码
    ├── frontend/                  # 前端源码（不含 node_modules）
    ├── pom.xml / README.md
    └── README-部署.md             # 部署说明
    ```

    jar 的构建过程：
    1. 前端构建（npm ci + npm run build）—— 界面打进 jar；
    2. mvn package 打可执行 jar；
    3. 组装目录并压缩为 zip。

.PARAMETER SkipTests
    跳过 mvn 的测试步骤（默认跳过：发布包构建不应重复跑全量测试，
    测试由 CI 与验收脚本负责）。

.PARAMETER SkipFrontend
    跳过前端构建，直接使用 src\main\resources\static 下已有的产物。

.PARAMETER MavenRepo
    Maven 本地仓库路径。缺省用 ~/.m2/repository；
    本机仓库在别处时用此参数指定，否则离线构建会因缺插件而失败。

.PARAMETER OutputDir
    zip 产出目录，缺省为工程根目录下的 dist/。

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts\release\build-release.ps1
    powershell -ExecutionPolicy Bypass -File scripts\release\build-release.ps1 -MavenRepo "d:\tools\m2repo"
#>

[CmdletBinding()]
param(
    [switch]$SkipTests,
    [switch]$SkipFrontend,
    [string]$MavenRepo,
    [string]$OutputDir
)

$ErrorActionPreference = 'Stop'
# 组装目录的实现。
function Invoke-Assembly {
    $script:stagingDir = $stagingDir
    $script:AppRoot = $AppRoot

    if (Test-Path $stagingDir) {
        Remove-Item $stagingDir -Recurse -Force
    }
    New-Item -ItemType Directory -Path $stagingDir -Force | Out-Null

    Write-Host "==> 组装发布目录"

    # 可执行 jar：固定文件名，不带版本号 —— 启停脚本按固定名引用，
    # 避免"改了版本号就要改脚本"的耦合。
    Copy-Item $jarFile.FullName (Join-Path $stagingDir 'agent-memory-kb.jar') -Force

    # 启停脚本提到发布包的根下，方便用户第一眼看到。
    Copy-Item (Join-Path $PSScriptRoot 'start.ps1') (Join-Path $stagingDir 'start.ps1') -Force
    Copy-Item (Join-Path $PSScriptRoot 'stop.ps1') (Join-Path $stagingDir 'stop.ps1') -Force

    # scripts/：ChromaDB 安装与启停、验收脚本。
    Copy-Item (Join-Path $AppRoot 'scripts') (Join-Path $stagingDir 'scripts') -Recurse -Force
    # 发布包里不要带本机凭据。
    $credentialInPackage = Join-Path $stagingDir 'scripts\.local-credentials.ps1'
    if (Test-Path $credentialInPackage) {
        Remove-Item $credentialInPackage -Force
    }

    # eval/：评测语料，用户可直接上传体验。
    if (Test-Path (Join-Path $AppRoot 'eval')) {
        Copy-Item (Join-Path $AppRoot 'eval') (Join-Path $stagingDir 'eval') -Recurse -Force
    }

    # 源码：便于二次开发与排障。
    Copy-Item (Join-Path $AppRoot 'src') (Join-Path $stagingDir 'src') -Recurse -Force
    # 源码里的 static 是构建产物，jar 内已含一份，不重复携带。
    $staticInPackage = Join-Path $stagingDir 'src\main\resources\static'
    if (Test-Path $staticInPackage) {
        Remove-Item $staticInPackage -Recurse -Force
    }

    # 前端源码。<b>排除 node_modules</b>：它有 100+ MB，且可由 npm ci 重建。
    # 用排除法而不是"先复制再删除"——后者会先拷贝 100+ MB 再删掉，
    # 既慢又容易因文件占用而删不干净。
    Copy-FilteredDirectory -Source (Join-Path $AppRoot 'frontend') `
        -Destination (Join-Path $stagingDir 'frontend') `
        -ExcludedDirectoryNames @('node_modules', 'dist') `
        -ExcludedFileNames @('.DS_Store')

    Copy-Item (Join-Path $AppRoot 'pom.xml') (Join-Path $stagingDir 'pom.xml') -Force
    Copy-Item (Join-Path $AppRoot 'README.md') (Join-Path $stagingDir 'README.md') -Force

    # 运行期数据目录：Chroma 持久化、记忆文件、日志都落在这里。
    New-Item -ItemType Directory -Path (Join-Path $stagingDir 'data') -Force | Out-Null

    # 部署说明
    $deployDoc = Join-Path $PSScriptRoot 'README-部署.md'
    if (Test-Path $deployDoc) {
        Copy-Item $deployDoc (Join-Path $stagingDir 'README-部署.md') -Force
    }
}

# 复制目录并排除指定子目录/文件。
# <b>不用 robocopy</b>：robocopy 的退出码语义（0=成功，1=有文件被复制，>=8 才是失败）
# 与 PowerShell 的 `$LASTEXITCODE` 判断习惯相反，直接用会造成误判；
# 且 robocopy 在部分 Windows 版本上对中文路径有编码问题。
function Copy-FilteredDirectory {
    param(
        [string]$Source,
        [string]$Destination,
        [string[]]$ExcludedDirectoryNames = @(),
        [string[]]$ExcludedFileNames = @()
    )

    if (-not (Test-Path $Source)) {
        return
    }

    New-Item -ItemType Directory -Path $Destination -Force | Out-Null

    Get-ChildItem -Path $Source -Force | ForEach-Object {
        if ($_.PSIsContainer) {
            if ($ExcludedDirectoryNames -notcontains $_.Name) {
                Copy-FilteredDirectory -Source $_.FullName `
                    -Destination (Join-Path $Destination $_.Name) `
                    -ExcludedDirectoryNames $ExcludedDirectoryNames `
                    -ExcludedFileNames $ExcludedFileNames
            }
        } elseif ($ExcludedFileNames -notcontains $_.Name) {
            Copy-Item $_.FullName (Join-Path $Destination $_.Name) -Force
        }
    }
}

$AppRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
Set-Location $AppRoot

if ([string]::IsNullOrWhiteSpace($OutputDir)) {
    $OutputDir = Join-Path $AppRoot 'dist'
}

# 从 pom.xml 读取版本号：版本号写两处必然漂移，从唯一的来源读取。
# 用 XML 解析而非正则：pom 里有命名空间与属性占位符，正则匹配 `${...}` 极易取错值。
$pomPath = Join-Path $AppRoot 'pom.xml'
if (-not (Test-Path $pomPath)) {
    throw "未找到 $pomPath"
}
[xml]$pom = Get-Content $pomPath -Raw
$version = $pom.project.version
if ([string]::IsNullOrWhiteSpace($version)) {
    throw "无法从 pom.xml 解析版本号。"
}
$artifactId = $pom.project.artifactId
$versionLabel = "$artifactId-$version"

Write-Host "==> 构建发布包：$versionLabel"

# ------------------------------------------------------------ 1. 前端构建 ----

$staticDir = Join-Path $AppRoot 'src\main\resources\static'

if (-not $SkipFrontend) {
    $frontendDir = Join-Path $AppRoot 'frontend'
    if (-not (Test-Path (Join-Path $frontendDir 'package.json'))) {
        throw "未找到 frontend\package.json，无法构建前端。"
    }

    Write-Host "==> 构建前端（npm ci）"
    Push-Location $frontendDir
    try {
        $npmCommand = Get-Command npm -ErrorAction SilentlyContinue
        if ($null -eq $npmCommand) {
            throw "未找到 npm。请安装 Node.js 22+ 并确保 npm 在 PATH 中。"
        }
        & $npmCommand.Source ci
        if ($LASTEXITCODE -ne 0) { throw "npm ci 失败（退出码 $LASTEXITCODE）。" }

        Write-Host "==> 构建前端（npm run build）"
        & $npmCommand.Source run build
        if ($LASTEXITCODE -ne 0) { throw "前端构建失败（退出码 $LASTEXITCODE）。" }
    } finally {
        Pop-Location
    }
}

if (-not (Test-Path (Join-Path $staticDir 'index.html'))) {
    throw "前端产物缺失：$staticDir\index.html。请去掉 -SkipFrontend 重新构建。"
}

# ------------------------------------------------------------ 2. 打包 jar ----

# <b>先确保 ChromaDB 在运行</b>：mvn package 会跑测试，
# 其中长期记忆相关的测试直接连本机 ChromaDB（不是 Mock）。
# Chroma 不在时这些测试会因"连接失败"而报错 —— 报错信息指向的是测试，
# 真正的原因却在环境里，排查方向容易被带偏。
# 因此构建前先把服务拉起来，构建后再把它停回原状。
$chromaScript = Join-Path $AppRoot 'scripts\chroma.ps1'
$chromaStartedByBuild = $false
if (Test-Path $chromaScript) {
    Write-Host "==> 准备 ChromaDB（部分测试直连本机 Chroma）"
    $chromaStatus = & $chromaScript -Action status 2>&1 | Out-String
    if ($chromaStatus -match '运行中') {
        Write-Host "    ChromaDB 已在运行，无需重复启动。"
    } else {
        Write-Host "    ChromaDB 未运行，尝试启动。"
        & $chromaScript -Action start
        $chromaStartedByBuild = $true
    }
}

$mavenArgs = @()
if (-not [string]::IsNullOrWhiteSpace($MavenRepo)) {
    $mavenArgs += "-Dmaven.repo.local=$MavenRepo"
}
if ($SkipTests) {
    $mavenArgs += '-DskipTests'
}

Write-Host "==> 打包 jar（mvn package）"
$mavenExitCode = 0
try {
    & mvn @mavenArgs clean package
    $mavenExitCode = $LASTEXITCODE
} finally {
    # 只停本次构建拉起来的那个 —— 用户原本在跑的不该被构建顺手关掉。
    if ($chromaStartedByBuild -and (Test-Path $chromaScript)) {
        Write-Host "==> 停止本次构建启动的 ChromaDB"
        & $chromaScript -Action stop
    }
}

if ($mavenExitCode -ne 0) {
    throw "mvn package 失败（退出码 $mavenExitCode）。"
}

$jarFile = Get-ChildItem (Join-Path $AppRoot 'target') -Filter "$artifactId-*.jar" |
    Where-Object { $_.Name -notlike '*-sources.jar' -and $_.Name -notlike '*.original' } |
    Select-Object -First 1
if ($null -eq $jarFile) {
    throw "未找到打包产物 target\$artifactId-*.jar。"
}
Write-Host "    jar: $($jarFile.Name) ($([math]::Round($jarFile.Length / 1MB, 1)) MB)"

# ------------------------------------------------------------ 3. 组装目录 ----

$stagingDir = Join-Path $OutputDir $versionLabel

# 并发保护：同一时刻只允许一个发布构建。
# 两个构建同时往同一个暂存目录写，会互相删除对方的中间产物
# （表现为"node_modules 目录非空"、"eval 莫名其妙消失"这类难查的问题），
# 因此用锁文件把并发构建挡在门外。
$lockFile = Join-Path $OutputDir '.build-release.lock'
if (Test-Path $lockFile) {
    $lockAge = (Get-Date) - (Get-Item $lockFile).LastWriteTime
    if ($lockAge.TotalMinutes -lt 30) {
        throw "已有发布构建在进行中（锁文件 $lockFile，$([int]$lockAge.TotalMinutes) 分钟前创建）。若确认无进程在跑，删除该文件后重试。"
    }
    Remove-Item $lockFile -Force
}
New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
Set-Content -Path $lockFile -Value $PID -Encoding ascii

try {
    Invoke-Assembly
} finally {
    Remove-Item $lockFile -Force -ErrorAction SilentlyContinue
}

# ------------------------------------------------------------ 4. 压缩 ----
$zipPath = Join-Path $OutputDir "$versionLabel.zip"
if (Test-Path $zipPath) {
    Remove-Item $zipPath -Force
}

Write-Host "==> 压缩为 zip"
# Compress-Archive 用 -Path 目录本身，保证 zip 解开后顶层就是版本目录，
# 而不是把目录内容平铺出来。
Compress-Archive -Path $stagingDir -DestinationPath $zipPath -CompressionLevel Optimal

$zipSize = [math]::Round((Get-Item $zipPath).Length / 1MB, 1)
Write-Host ""
Write-Host "=========================================================="
Write-Host " 发布包构建完成"
Write-Host "=========================================================="
Write-Host "  zip : $zipPath ($zipSize MB)"
Write-Host "  目录 : $stagingDir"
Write-Host "=========================================================="

