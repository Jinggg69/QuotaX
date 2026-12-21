#requires -Version 5.1
[CmdletBinding()]
param([switch]$SkipBuild, [switch]$UseIdeaConfig)

$ErrorActionPreference = 'Stop'
$backend = Join-Path $PSScriptRoot '../backend'
$jar = Join-Path $backend 'quotax-server/target/quotax-server.jar'

# 仅在显式选择本机 IDEA 配置时复用 QuotaX 应用的数据库和运营密码。
function Import-QuotaXIdeaCredentials {
    $file = Join-Path $backend '.idea/workspace.xml'
    if (-not (Test-Path -LiteralPath $file)) { throw '未找到 backend/.idea/workspace.xml，请去掉 -UseIdeaConfig 手动输入密码。' }
    try {
        $xml = New-Object System.Xml.XmlDocument
        $xml.XmlResolver = $null
        $xml.Load((Resolve-Path -LiteralPath $file).Path)
    } catch {
        throw '无法读取 IDEA 运行配置，请检查 workspace.xml。'
    }
    $config = $xml.SelectSingleNode("//configuration[@name='QuotaXApplication']/envs")
    if (-not $config) { throw '未找到 IDEA 的 QuotaXApplication 运行配置。' }
    if ($env:QUOTAX_DB_URL -or $env:SPRING_DATASOURCE_URL -or $env:SPRING_DATASOURCE_USERNAME -or
        $env:SPRING_DATASOURCE_PASSWORD -or ($env:QUOTAX_DB_USER -and $env:QUOTAX_DB_USER -cne 'quotax') -or
        $config.SelectSingleNode("env[@name='QUOTAX_DB_URL' or @name='QUOTAX_DB_USER' or @name='SPRING_DATASOURCE_URL']")) {
        throw '-UseIdeaConfig 只适用于默认本机 quotax 库。自定义数据库请去掉此选项并单独配置凭据。'
    }
    foreach ($name in 'QUOTAX_DB_PASSWORD', 'QUOTAX_OPERATOR_PASSWORD') {
        $entry = $config.SelectSingleNode("env[@name='$name']")
        if (-not $entry -or [string]::IsNullOrWhiteSpace($entry.GetAttribute('value'))) {
            throw "IDEA 的 QuotaXApplication 未设置 $name，请去掉 -UseIdeaConfig 手动输入密码。"
        }
        [Environment]::SetEnvironmentVariable($name, $entry.GetAttribute('value'), 'Process')
    }
    Write-Host '使用 IDEA 的 QuotaXApplication 密码配置，连接本机 127.0.0.1:3306/quotax。'
}

# 仅在当前终端未配置时隐藏读取凭据，禁止把凭据作为命令行参数。
function Read-QuotaXCredential {
    param([string]$Name, [string]$Prompt)
    $value = [Environment]::GetEnvironmentVariable($Name)
    if (-not [string]::IsNullOrWhiteSpace($value)) { return $value }
    $secure = Read-Host $Prompt -AsSecureString
    try {
        if ($secure.Length -eq 0) { throw "$Name 不能为空" }
        return [System.Net.NetworkCredential]::new('', $secure).Password
    } finally {
        $secure.Dispose()
    }
}

if (-not $SkipBuild) {
    Push-Location $backend
    try {
        $wrapper = if ($PSVersionTable.PSEdition -eq 'Desktop' -or $IsWindows) { '.\mvnw.cmd' } else { './mvnw' }
        & $wrapper -DskipTests package
        if ($LASTEXITCODE -ne 0) { throw '后端构建失败，请检查 JDK 及 Maven 输出。' }
    } finally {
        Pop-Location
    }
}
if (-not (Test-Path -LiteralPath $jar)) { throw '请先去掉 -SkipBuild 构建后端。' }

$previous = @{}
foreach ($name in 'QUOTAX_PROVIDER_TYPE', 'QUOTAX_DB_PASSWORD', 'QUOTAX_OPERATOR_PASSWORD', 'DEEPSEEK_API_KEY') {
    $previous[$name] = [Environment]::GetEnvironmentVariable($name)
}
try {
    if ($UseIdeaConfig) {
        Import-QuotaXIdeaCredentials
    } else {
        $env:QUOTAX_DB_PASSWORD = Read-QuotaXCredential 'QUOTAX_DB_PASSWORD' 'MySQL 数据库用户密码（默认用户 quotax）'
        $env:QUOTAX_OPERATOR_PASSWORD = Read-QuotaXCredential 'QUOTAX_OPERATOR_PASSWORD' '本次管理台登录密码'
    }
    $env:DEEPSEEK_API_KEY = Read-QuotaXCredential 'DEEPSEEK_API_KEY' 'DeepSeek API Key'
    $env:QUOTAX_PROVIDER_TYPE = 'deepseek'
    Write-Host '已选择 DeepSeek。所有应用调用都会发送真实请求并可能产生费用。按 Ctrl+C 停止后端。'
    & java -jar $jar
    if ($LASTEXITCODE -ne 0) { throw '后端已停止，请检查上面的错误信息。' }
} finally {
    foreach ($name in $previous.Keys) {
        [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process')
    }
}
