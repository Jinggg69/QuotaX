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
    if ($actual -ne $Expected) { throw "Line $($MyInvocation.ScriptLineNumber): expected HTTP $Expected, got $actual" }
}

$admin = "$BaseUrl/admin/v1"
Assert-Status 200 { Invoke-WebRequest "$BaseUrl/actuator/health" -UseBasicParsing }
Assert-Status 200 { Invoke-WebRequest "$BaseUrl/v3/api-docs" -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$admin/apps" -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$admin/quota" -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$admin/usage" -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$admin/statements" -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$admin/statements/preview" -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$admin/recon-diffs" -UseBasicParsing }
$csrf = Invoke-RestMethod "$admin/session/csrf" -SessionVariable session
$headers = @{}
$headers[$csrf.headerName] = $csrf.token
Invoke-RestMethod "$admin/session/login" -Method Post -WebSession $session -Headers $headers -Body @{
    username = $(if ($env:QUOTAX_OPERATOR_USERNAME) { $env:QUOTAX_OPERATOR_USERNAME } else { 'Havertz' })
    password = $env:QUOTAX_OPERATOR_PASSWORD
}
$operator = Invoke-RestMethod "$admin/session" -WebSession $session
if ($operator.providerType -ne 'mock') { throw 'Mock smoke tests cannot run against a live provider.' }
$csrf = Invoke-RestMethod "$admin/session/csrf" -WebSession $session
$headers[$csrf.headerName] = $csrf.token
# 只共享登录 Cookie，避免 PowerShell 会话沿用此前写请求的 CSRF 请求头。
$withoutCsrf = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$withoutCsrf.Cookies = $session.Cookies
Assert-Status 403 { Invoke-WebRequest "$admin/apps" -Method Post -WebSession $withoutCsrf -UseBasicParsing }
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
Assert-Status 404 { Invoke-WebRequest "$BaseUrl/v1/calls/example" -Headers $bearer -UseBasicParsing }
$previewBefore = Invoke-RestMethod "$admin/statements/preview" -WebSession $session
if ($previewBefore.status -ne 'PREVIEW') { throw 'Expected PREVIEW status from statement preview' }
$summaryKey = "smoke-summary-$([guid]::NewGuid())"
$callHeaders = @{
    Authorization = "Bearer $($key.secret)"
    'Idempotency-Key' = $summaryKey
}
$summaryBody = '{"text":"0123456789","maxOutputTokens":10}'
$firstCall = Invoke-RestMethod "$BaseUrl/v1/calls/summary" -Method Post -Headers $callHeaders -ContentType 'application/json' -Body $summaryBody
$repeatCall = Invoke-RestMethod "$BaseUrl/v1/calls/summary" -Method Post -Headers $callHeaders -ContentType 'application/json' -Body $summaryBody
if ($firstCall.status -ne 'SETTLED' -or $firstCall.reservedPoints -cne '30' -or $firstCall.chargedPoints -cne '18' -or
    $firstCall.inputTokens -ne 8 -or $firstCall.outputTokens -ne 5 -or -not $firstCall.settlementLedgerId -or
    -not $firstCall.result -or $repeatCall.requestId -ne $firstCall.requestId -or
    $repeatCall.settlementLedgerId -ne $firstCall.settlementLedgerId) {
    throw 'Summary call or idempotent retry did not return the expected settlement'
}
$queriedCall = Invoke-RestMethod "$BaseUrl/v1/calls/$($firstCall.requestId)" -Headers $bearer
if ($queriedCall.requestId -ne $firstCall.requestId -or $queriedCall.status -ne 'SETTLED' -or
    $queriedCall.chargedPoints -cne '18' -or $queriedCall.result -ne $firstCall.result) {
    throw 'Call lookup did not match the settled summary call'
}
Assert-Status 409 { Invoke-WebRequest "$BaseUrl/v1/calls/summary" -Method Post -Headers $callHeaders -ContentType 'application/json' -Body '{"text":"0123456789","maxOutputTokens":9}' -UseBasicParsing }
$afterSummaryBalance = Invoke-RestMethod "$admin/quota" -WebSession $session
if ($afterSummaryBalance.available -cne [string]([long]$currentBalance.available - 18) -or
    $afterSummaryBalance.held -cne $currentBalance.held -or
    $afterSummaryBalance.version -cne [string]([long]$currentBalance.version + 2)) {
    throw 'Summary settlement did not update quota balance accurately'
}
$callLedgers = Invoke-RestMethod "$admin/ledger?appId=$($app.id)" -WebSession $session
$reserveEntries = @($callLedgers | Where-Object { $_.reference -ceq $firstCall.requestId -and $_.action -eq 'RESERVE' })
$settleEntries = @($callLedgers | Where-Object { $_.reference -ceq $firstCall.requestId -and $_.action -eq 'SETTLE' })
if ($reserveEntries.Count -ne 1 -or $settleEntries.Count -ne 1 -or
    $settleEntries[0].id -ne $firstCall.settlementLedgerId -or $settleEntries[0].chargedPoints -cne '18') {
    throw 'Summary call ledger entries did not match reserve and settle actions'
}
$classifyHeaders = @{
    Authorization = "Bearer $($key.secret)"
    'Idempotency-Key' = "smoke-classify-$([guid]::NewGuid())"
}
$classifyCall = Invoke-RestMethod "$BaseUrl/v1/calls/classify" -Method Post -Headers $classifyHeaders -ContentType 'application/json' -Body '{"text":"客户工单分类验证"}'
if ($classifyCall.status -ne 'SETTLED' -or $classifyCall.reservedPoints -cne '5' -or $classifyCall.chargedPoints -cne '5') {
    throw 'Classify per-call route did not settle for 5 points'
}
$bookDay = $settleEntries[0].bookDay
$usage = Invoke-RestMethod "$admin/usage?appId=$($app.id)&date=$bookDay&status=SETTLED" -WebSession $session
$summaryUsage = @($usage | Where-Object { $_.call.requestId -ceq $firstCall.requestId })
$classifyUsage = @($usage | Where-Object { $_.call.requestId -ceq $classifyCall.requestId })
if ($summaryUsage.Count -ne 1 -or $classifyUsage.Count -ne 1 -or
    $null -ne $summaryUsage[0].call.result -or $summaryUsage[0].routeCode -ne 'summary' -or
    $summaryUsage[0].call.chargedPoints -cne '18' -or $classifyUsage[0].call.chargedPoints -cne '5') {
    throw 'Usage query did not return expected settled calls without result text'
}
$previewAfter = Invoke-RestMethod "$admin/statements/preview" -WebSession $session
$previewApp = @($previewAfter.applications | Where-Object { $_.appId -ceq $app.id })
if ($previewAfter.status -ne 'PREVIEW' -or $previewAfter.bookDay -ne $bookDay -or
    $previewAfter.chargedPoints -cne [string]([long]$previewBefore.chargedPoints + 23) -or
    $previewApp.Count -ne 1 -or $previewApp[0].count -ne 2 -or
    $previewApp[0].inputTokens -ne 8 -or $previewApp[0].outputTokens -ne 5 -or
    $previewApp[0].chargedPoints -cne '23') {
    throw 'Statement preview did not match settled summary and classify charges'
}
$todayLines = Invoke-RestMethod "$admin/statements/$bookDay/lines" -WebSession $session
$summaryLine = @($todayLines | Where-Object { $_.requestId -ceq $firstCall.requestId })
$classifyLine = @($todayLines | Where-Object { $_.requestId -ceq $classifyCall.requestId })
if ($summaryLine.Count -ne 1 -or $summaryLine[0].callLedgerId -ne $firstCall.settlementLedgerId -or
    -not $summaryLine[0].providerReceiptId -or $summaryLine[0].chargedPoints -cne '18' -or
    $classifyLine.Count -ne 1 -or $classifyLine[0].chargedPoints -cne '5') {
    throw 'Today statement lines did not trace back to calls, ledgers and receipts'
}
Assert-Status 403 { Invoke-WebRequest "$admin/statements/$bookDay/generate" -Method Post -WebSession $withoutCsrf -UseBasicParsing }
Assert-Status 409 { Invoke-WebRequest "$admin/statements/$bookDay/generate" -Method Post -WebSession $session -Headers $headers -UseBasicParsing }
Assert-Status 404 { Invoke-WebRequest "$admin/statements/2099-01-01/lines" -WebSession $session -UseBasicParsing }
$yesterday = ([DateTime]::ParseExact($bookDay, 'yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture)).AddDays(-1).ToString('yyyy-MM-dd')
$genFirst = Invoke-RestMethod "$admin/statements/$yesterday/generate" -Method Post -WebSession $session -Headers $headers
$genSecond = Invoke-RestMethod "$admin/statements/$yesterday/generate" -Method Post -WebSession $session -Headers $headers
if ($genFirst.bookDay -ne $yesterday -or $genSecond.bookDay -ne $yesterday -or
    $genFirst.chargedPoints -cne $genSecond.chargedPoints -or $genFirst.status -ne $genSecond.status) {
    throw 'Repeated statement generation did not preserve the original daily statement'
}
$statements = Invoke-RestMethod "$admin/statements" -WebSession $session
if ($yesterday -notin $statements.bookDay) {
    throw 'Generated daily statement did not appear in statement list'
}
Assert-Status 200 { Invoke-WebRequest "$admin/statements/$yesterday/lines" -WebSession $session -UseBasicParsing }
Assert-Status 403 { Invoke-WebRequest "$admin/recon-diffs/scan" -Method Post -WebSession $withoutCsrf -UseBasicParsing }
Assert-Status 400 { Invoke-WebRequest "$admin/recon-diffs?status=INVALID" -WebSession $session -UseBasicParsing }
Assert-Status 404 { Invoke-WebRequest "$admin/recon-diffs/$([guid]::NewGuid())/actions" -Method Post -WebSession $session -Headers $headers -ContentType 'application/json' -Body '{"type":"RECHECK","operationId":"missing-diff-op","reason":"smoke"}' -UseBasicParsing }
[void](Invoke-RestMethod "$admin/recon-diffs/scan?date=$yesterday" -Method Post -WebSession $session -Headers $headers)
$statementsAfterScan = Invoke-RestMethod "$admin/statements" -WebSession $session
$yesterdayStatement = @($statementsAfterScan | Where-Object { $_.bookDay -eq $yesterday })
if ($yesterdayStatement.Count -ne 1 -or $yesterdayStatement[0].status -ne 'PUBLISHED') {
    throw 'Clean draft statement was not published after reconciliation scan'
}
if ($env:QUOTAX_DEMO_ENABLED -eq 'true') {
    $overCapKey = "smoke-overcap-$([guid]::NewGuid())"
    $overCapBody = @{
        appId = $app.id
        requestKey = $overCapKey
        routeCode = 'summary'
        scenario = 'OVER_CAP'
        parameters = @{ text = '0123456789'; maxOutputTokens = 10 }
    } | ConvertTo-Json -Depth 4 -Compress
    $overCapCall = Invoke-RestMethod "$admin/demo/calls" -Method Post -WebSession $session -Headers $headers -ContentType 'application/json' -Body $overCapBody
    if ($overCapCall.status -ne 'PENDING_REVIEW' -or $overCapCall.reservedPoints -cne '30') {
        throw 'OVER_CAP demo call did not enter PENDING_REVIEW with 30 reserved points'
    }
    $scanDiffs = Invoke-RestMethod "$admin/recon-diffs/scan" -Method Post -WebSession $session -Headers $headers
    $capDiffs = @($scanDiffs | Where-Object { $_.rule -eq 'OVER_CAP_CHARGE' -and $_.status -eq 'OPEN' -and ($overCapCall.requestId -in $_.evidenceIds) })
    if ($capDiffs.Count -ne 1 -or $capDiffs[0].expected -cne '35' -or $capDiffs[0].actual -cne '30') {
        throw 'Reconciliation scan did not create expected OVER_CAP_CHARGE difference'
    }
    $capOpId = "smoke-cap-approve-$([guid]::NewGuid())"
    $approveBody = @{ type = 'APPROVE_CAP'; operationId = $capOpId; reason = 'Smoke AC-12 cap approval' } | ConvertTo-Json -Compress
    $approved = Invoke-RestMethod "$admin/recon-diffs/$($capDiffs[0].id)/actions" -Method Post -WebSession $session -Headers $headers -ContentType 'application/json' -Body $approveBody
    $approvedRepeat = Invoke-RestMethod "$admin/recon-diffs/$($capDiffs[0].id)/actions" -Method Post -WebSession $session -Headers $headers -ContentType 'application/json' -Body $approveBody
    if ($approved.status -ne 'RESOLVED' -or $approvedRepeat.status -ne 'RESOLVED') {
        throw 'APPROVE_CAP action or idempotent retry did not resolve OVER_CAP_CHARGE'
    }
    $conflictApprove = @{ type = 'APPROVE_CAP'; operationId = $capOpId; reason = 'Different reason' } | ConvertTo-Json -Compress
    Assert-Status 409 { Invoke-WebRequest "$admin/recon-diffs/$($capDiffs[0].id)/actions" -Method Post -WebSession $session -Headers $headers -ContentType 'application/json' -Body $conflictApprove -UseBasicParsing }
    $settledCapCall = Invoke-RestMethod "$BaseUrl/v1/calls/$($overCapCall.requestId)" -Headers $bearer
    if ($settledCapCall.status -ne 'SETTLED' -or $settledCapCall.chargedPoints -cne '30') {
        throw 'Approved OVER_CAP call did not settle at 30 points'
    }
}
$otherApp = Invoke-RestMethod "$admin/apps" -Method Post -WebSession $session -Headers $headers -ContentType 'application/json' -Body (@{name = "smoke-other-$([guid]::NewGuid())"} | ConvertTo-Json)
$otherKey = Invoke-RestMethod "$admin/apps/$($otherApp.id)/keys" -Method Post -WebSession $session -Headers $headers
Assert-Status 404 { Invoke-WebRequest "$BaseUrl/v1/calls/$($firstCall.requestId)" -Headers @{Authorization = "Bearer $($otherKey.secret)"} -UseBasicParsing }
Assert-Status 404 { Invoke-WebRequest "$BaseUrl/v1/calls/unknown-route" -Method Post -Headers @{Authorization = "Bearer $($key.secret)"; 'Idempotency-Key' = "smoke-unknown-$([guid]::NewGuid())"} -ContentType 'application/json' -Body '{"text":"hello"}' -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$admin/apps" -Headers $bearer -UseBasicParsing }
Assert-Status 404 { Invoke-WebRequest "$admin/apps/$([guid]::NewGuid())/keys/$($key.id)" -Method Delete -WebSession $session -Headers $headers -UseBasicParsing }
Assert-Status 204 { Invoke-WebRequest "$admin/apps/$($app.id)/keys/$($key.id)" -Method Delete -WebSession $session -Headers $headers -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$BaseUrl/v1/calls/example" -Headers $bearer -UseBasicParsing }
$beforeRevokedCall = Invoke-RestMethod "$admin/quota" -WebSession $session
$callHeaders['Idempotency-Key'] = "smoke-revoked-$([guid]::NewGuid())"
Assert-Status 401 { Invoke-WebRequest "$BaseUrl/v1/calls/summary" -Method Post -Headers $callHeaders -ContentType 'application/json' -Body $summaryBody -UseBasicParsing }
$afterRevokedCall = Invoke-RestMethod "$admin/quota" -WebSession $session
if ($afterRevokedCall.version -cne $beforeRevokedCall.version) {
    throw 'A revoked key changed the quota balance'
}
Assert-Status 204 { Invoke-WebRequest "$admin/session/logout" -Method Post -WebSession $session -Headers $headers -UseBasicParsing }
Assert-Status 401 { Invoke-WebRequest "$admin/apps" -WebSession $session -UseBasicParsing }
Write-Output 'QuotaX smoke checks passed.'
