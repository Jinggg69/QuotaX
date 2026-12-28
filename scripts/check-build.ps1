#requires -Version 5.1
[CmdletBinding()]
param(
    [switch]$Staged,
    [switch]$Offline
)

$ErrorActionPreference = 'Stop'
$repository = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path

# 立即检查外部命令的退出码，阻止后续成功步骤掩盖构建失败。
function Assert-QuotaXBuildStep {
    param([string]$Step)
    if ($LASTEXITCODE -ne 0) {
        throw "$Step 失败，退出码 $LASTEXITCODE"
    }
}

# 锁定 HEAD 或暂存区的 Git 树，保证前后端来自同一份文件快照。
function Get-QuotaXBuildTree {
    if ($Staged) {
        $tree = git -C $repository write-tree
    } else {
        $tree = git -C $repository rev-parse --verify 'HEAD^{tree}'
    }
    Assert-QuotaXBuildStep '读取 Git 快照'
    if ($tree -notmatch '^(?:[0-9a-f]{40}|[0-9a-f]{64})$') {
        throw '无法确定待检查的 Git 快照'
    }
    return $tree
}

$source = if ($Staged) { '暂存区' } else { 'HEAD' }
$snapshot = Get-QuotaXBuildTree
Write-Host "正在检查 $source 快照 $snapshot"
$tempRoot = (Resolve-Path -LiteralPath ([System.IO.Path]::GetTempPath())).Path
$directory = Join-Path $tempRoot ('quotax-check-' + [guid]::NewGuid().ToString('N'))
$archive = Join-Path $directory 'snapshot.tar'
$null = New-Item -ItemType Directory -Path $directory
try {
    git -C $repository archive --format=tar --output=$archive $snapshot -- backend frontend
    Assert-QuotaXBuildStep '导出源码'
    tar.exe -xf $archive -C $directory
    Assert-QuotaXBuildStep '解包源码'

    Push-Location -LiteralPath (Join-Path $directory 'backend')
    try {
        $mavenArgs = @('package')
        if ($Offline) { $mavenArgs += '-o' }
        .\mvnw.cmd @mavenArgs
        Assert-QuotaXBuildStep '后端测试与打包'
    } finally {
        Pop-Location
    }

    Push-Location -LiteralPath (Join-Path $directory 'frontend')
    try {
        $npmArgs = @('ci', '--include=dev', '--no-audit', '--no-fund')
        if ($Offline) { $npmArgs += '--offline' }
        npm.cmd @npmArgs
        Assert-QuotaXBuildStep '安装前端依赖'
        npm.cmd test
        Assert-QuotaXBuildStep '前端测试'
        npm.cmd run build
        Assert-QuotaXBuildStep '前端类型检查与构建'
    } finally {
        Pop-Location
    }

    if ((Get-QuotaXBuildTree) -ne $snapshot) {
        throw "检查期间 $source 已变更，请重新检查"
    }
} finally {
    # 只清理本次在临时目录下创建的普通目录，遇到目录链接时保留现场。
    $target = Get-Item -LiteralPath $directory -Force
    if ((Resolve-Path -LiteralPath $directory).Path -ne $directory -or
        $target.Parent.FullName -ne (Split-Path -Path $directory -Parent) -or
        ($target.Attributes -band [System.IO.FileAttributes]::ReparsePoint) -or
        (Get-ChildItem -LiteralPath $directory -Recurse -Force -Attributes ReparsePoint | Select-Object -First 1)) {
        Write-Warning "临时目录校验失败，已保留 $directory"
    } else {
        Remove-Item -LiteralPath $directory -Recurse -Force
    }
}
Write-Host "$source 构建通过，快照 $snapshot"
