#requires -Version 5.1
[CmdletBinding()]
param([switch]$CheckAccount)

$ErrorActionPreference = 'Stop'

# 只向官方固定地址查询账号信息，禁止重定向和输出错误响应正文。
function Get-DeepSeekAccountData {
    param(
        [ValidateSet('models', 'user/balance')][string]$Path,
        [securestring]$Token
    )

    try {
        if ($PSVersionTable.PSVersion.Major -eq 5) {
            # Windows PowerShell 5.1 未提供 -Token，仅在发送请求时构造认证头。
            $auth = @{
                UseBasicParsing = $true
                Headers = @{ Authorization = 'Bearer ' + [System.Net.NetworkCredential]::new('', $Token).Password }
            }
        } else {
            $auth = @{ Authentication = 'Bearer'; Token = $Token }
        }
        Invoke-RestMethod -Uri "https://api.deepseek.com/$Path" -Method Get `
            @auth -MaximumRedirection 0 -TimeoutSec 15 `
            -Verbose:$false -Debug:$false
    } catch {
        $status = [int]$_.Exception.Response.StatusCode
        if ($status -eq 401) { throw 'DeepSeek rejected the API key (HTTP 401).' }
        if ($status) { throw "DeepSeek $Path check failed (HTTP $status)." }
        throw "Could not reach DeepSeek $Path. Check network connectivity."
    }
}

if (-not $CheckAccount) {
    Push-Location (Join-Path $PSScriptRoot '../backend')
    try {
        $wrapper = if ($PSVersionTable.PSEdition -eq 'Desktop' -or $IsWindows) { '.\mvnw.cmd' } else { './mvnw' }
        & $wrapper -o '-Dtest=DeepSeekProtocolTest,DeepSeekProviderGatewayTest,ProviderDemoTest,DefaultPricingPolicyTest' `
            '-Dsurefire.failIfNoSpecifiedTests=false' test
        if ($LASTEXITCODE -ne 0) {
            throw 'Offline checks failed. For an empty Maven cache, run the normal backend build first.'
        }
    } finally {
        Pop-Location
    }
    Write-Output 'Offline checks passed. DeepSeek account not queried. Use -CheckAccount for read-only checks.'
    return
}

$model = if ($env:DEEPSEEK_MODEL) { $env:DEEPSEEK_MODEL } else { 'deepseek-flash' }
$token = if ($env:DEEPSEEK_API_KEY) {
    ConvertTo-SecureString $env:DEEPSEEK_API_KEY -AsPlainText -Force
} else {
    Read-Host 'DeepSeek API key (hidden)' -AsSecureString
}
try {
    if ($token.Length -eq 0) { throw 'DeepSeek API key is empty.' }
    $models = Get-DeepSeekAccountData -Path 'models' -Token $token
    if ($models.data.id -cnotcontains $model) { throw 'Requested model is not listed for this account.' }
    $balance = Get-DeepSeekAccountData -Path 'user/balance' -Token $token
    if ($balance.is_available -isnot [bool] -or -not $balance.is_available) {
        throw 'DeepSeek account balance is unavailable or insufficient.'
    }
    Write-Output "Account checks passed for $model. No inference request was sent."
} finally {
    $token.Dispose()
}
