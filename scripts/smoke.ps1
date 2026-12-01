param([string]$BaseUrl = 'http://localhost:8080')
$ErrorActionPreference = 'Stop'
if (-not $env:QUOTAX_OPERATOR_PASSWORD) { throw 'Set QUOTAX_OPERATOR_PASSWORD first.' }

# 执行 HTTP 请求并断言响应状态码与预期一致。
function Assert-Status([int]$Expected, [scriptblock]$Request) {
    try { $actual = (& $Request).StatusCode }
    catch {
        if (-not $_.Exception.Response) { throw }
        $actual = [int]$_.Exception.Response.StatusCode
    }
    if ($actual -ne $Expected) { throw "Expected HTTP $Expected, got $actual" }
}

$admin = "$BaseUrl/admin/v1"
Assert-Status 200 { Invoke-WebRequest "$BaseUrl/actuator/health" -UseBasicParsing }
Assert-Status 200 { Invoke-WebRequest "$BaseUrl/v3/api-docs" -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$admin/apps" -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$admin/quota" -UseBasicParsing }
$csrf = Invoke-RestMethod "$admin/session/csrf" -SessionVariable session
$headers = @{}
$headers[$csrf.headerName] = $csrf.token
Invoke-RestMethod "$admin/session/login" -Method Post -WebSession $session -Headers $headers -Body @{
    username = $(if ($env:QUOTAX_OPERATOR_USERNAME) { $env:QUOTAX_OPERATOR_USERNAME } else { 'operator' })
    password = $env:QUOTAX_OPERATOR_PASSWORD
}
$csrf = Invoke-RestMethod "$admin/session/csrf" -WebSession $session
$headers[$csrf.headerName] = $csrf.token
Assert-Status 403 { Invoke-WebRequest "$admin/apps" -Method Post -WebSession $session -UseBasicParsing }
Assert-Status 400 { Invoke-WebRequest "$admin/apps" -Method Post -WebSession $session -Headers $headers -ContentType 'application/json' -Body '{"name":""}' -UseBasicParsing }
$app = Invoke-RestMethod "$admin/apps" -Method Post -WebSession $session -Headers $headers -ContentType 'application/json' -Body (@{name = "smoke-$([guid]::NewGuid())"} | ConvertTo-Json)
$key = Invoke-RestMethod "$admin/apps/$($app.id)/keys" -Method Post -WebSession $session -Headers $headers
$listed = Invoke-RestMethod "$admin/apps/$($app.id)/keys" -WebSession $session
if (($listed | ConvertTo-Json -Depth 4).Contains($key.secret)) { throw 'Key listing exposed a secret' }
$balanceResponse = Invoke-WebRequest "$admin/quota" -WebSession $session -UseBasicParsing
if ($balanceResponse.StatusCode -ne 200) { throw 'Expected HTTP 200 from the quota balance endpoint' }
$balance = $balanceResponse.Content | ConvertFrom-Json
foreach ($field in @('available', 'held', 'version')) {
    if ($balance.$field -isnot [string] -or $balance.$field -notmatch '^(0|[1-9][0-9]*)$') {
        throw "Expected quota balance field $field to contain a non-negative integer string"
    }
}
Assert-Status 401 { Invoke-WebRequest "$BaseUrl/v1/calls/example" -WebSession $session -UseBasicParsing }
$bearer = @{Authorization = "Bearer $($key.secret)"}
Assert-Status 501 { Invoke-WebRequest "$BaseUrl/v1/calls/example" -Headers $bearer -UseBasicParsing }
$bearer['Idempotency-Key'] = 'smoke-01'
Assert-Status 501 { Invoke-WebRequest "$BaseUrl/v1/calls/summary" -Method Post -Headers $bearer -ContentType 'application/json' -Body '{"text":"0123456789","maxOutputTokens":10}' -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$admin/apps" -Headers $bearer -UseBasicParsing }
Assert-Status 404 { Invoke-WebRequest "$admin/apps/$([guid]::NewGuid())/keys/$($key.id)" -Method Delete -WebSession $session -Headers $headers -UseBasicParsing }
Assert-Status 204 { Invoke-WebRequest "$admin/apps/$($app.id)/keys/$($key.id)" -Method Delete -WebSession $session -Headers $headers -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$BaseUrl/v1/calls/example" -Headers $bearer -UseBasicParsing }
Assert-Status 204 { Invoke-WebRequest "$admin/session/logout" -Method Post -WebSession $session -Headers $headers -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$admin/apps" -WebSession $session -UseBasicParsing }
Write-Output 'QuotaX smoke checks passed.'
