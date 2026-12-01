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
$grantInput = @{
    operationId = "smoke-grant-$([guid]::NewGuid())"
    points = '100'
    reason = 'Quota smoke check'
}
$grantBody = $grantInput | ConvertTo-Json -Compress
$firstGrant = Invoke-RestMethod "$admin/grants" -Method Post -WebSession $session -Headers $headers -ContentType 'application/json' -Body $grantBody
$repeatGrant = Invoke-RestMethod "$admin/grants" -Method Post -WebSession $session -Headers $headers -ContentType 'application/json' -Body $grantBody
if ($firstGrant.operationId -ne $grantInput.operationId -or -not $firstGrant.ledgerId -or
    $repeatGrant.ledgerId -ne $firstGrant.ledgerId -or
    ($repeatGrant.balance | ConvertTo-Json -Compress) -cne ($firstGrant.balance | ConvertTo-Json -Compress)) {
    throw 'Grant retry did not return the original receipt'
}
$currentBalance = Invoke-RestMethod "$admin/quota" -WebSession $session
if ($currentBalance.available -cne [string]([long]$balance.available + 100) -or
    $currentBalance.held -cne $balance.held -or
    $currentBalance.version -cne [string]([long]$balance.version + 1)) {
    throw 'Grant did not increase the balance exactly once'
}
$allEntries = Invoke-RestMethod "$admin/ledger" -WebSession $session
$entries = @($allEntries | Where-Object { $_.reference -ceq $grantInput.operationId })
if ($entries.Count -ne 1 -or $entries[0].id -ne $firstGrant.ledgerId -or
    $entries[0].action -ne 'GRANT' -or $entries[0].chargedPoints -cne '0' -or
    $entries[0].before.available -cne $balance.available -or
    $entries[0].after.available -cne $currentBalance.available) {
    throw 'Grant ledger does not match its balance change'
}
$date = $entries[0].bookDay
$datedEntries = Invoke-RestMethod "$admin/ledger?date=$date" -WebSession $session
$appEntries = Invoke-RestMethod "$admin/ledger?appId=$($app.id)&date=$date" -WebSession $session
if ($firstGrant.ledgerId -notin $datedEntries.id -or $firstGrant.ledgerId -in $appEntries.id) {
    throw 'Shared grant did not match ledger date or application filtering'
}
$grantInput.points = '101'
$conflictBody = $grantInput | ConvertTo-Json -Compress
Assert-Status 409 { Invoke-WebRequest "$admin/grants" -Method Post -WebSession $session -Headers $headers -ContentType 'application/json' -Body $conflictBody -UseBasicParsing }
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
