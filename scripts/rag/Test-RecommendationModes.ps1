param(
    [Parameter(Mandatory)][uri]$Origin,
    [Parameter(Mandatory)][string]$Output,
    [string]$Username = 'user01',
    [string]$Fixture = (Join-Path $PSScriptRoot 'fixtures/catalog-broad-holdout.json'),
    [ValidateSet('VECTOR_ONLY', 'CHAT_ASSISTED')][string[]]$Modes = @('VECTOR_ONLY', 'CHAT_ASSISTED')
)

$ErrorActionPreference = 'Stop'
if ($Origin.Scheme -ne 'http' -or $Origin.Host -ne '127.0.0.1' -or $Origin.PathAndQuery -ne '/') {
    throw 'Use the HTTP origin of a loopback evaluation server.'
}
$originUrl = $Origin.GetLeftPart([UriPartial]::Authority)
$questions = Get-Content -LiteralPath $Fixture -Raw -Encoding utf8 | ConvertFrom-Json -AsHashtable
$completed = @{}
if (Test-Path -LiteralPath $Output) {
    Get-Content -LiteralPath $Output -Encoding utf8 | ForEach-Object {
        $previous = $_ | ConvertFrom-Json
        $completed["$($previous.id)/$($previous.mode)"] = $true
    }
}
$password = if ($env:LIBRARY_EVAL_PASSWORD) {
    ConvertTo-SecureString $env:LIBRARY_EVAL_PASSWORD -AsPlainText -Force
} else {
    Read-Host 'Library student password' -AsSecureString
}
$loginBody = @{username = $Username; password = [Net.NetworkCredential]::new('', $password).Password}
$password.Dispose()
try {
    $token = Invoke-RestMethod "$originUrl/api/auth/csrf" -SessionVariable session -TimeoutSec 10
    $null = Invoke-WebRequest "$originUrl/api/auth/login" -WebSession $session -Method Post -Body $loginBody `
        -Headers @{$token.headerName = $token.token} -TimeoutSec 10
} finally {
    $loginBody.Clear()
}
$token = Invoke-RestMethod "$originUrl/api/auth/csrf" -WebSession $session -TimeoutSec 10
$headers = @{$token.headerName = $token.token}
$categories = Invoke-RestMethod "$originUrl/api/categories" -WebSession $session -TimeoutSec 10
foreach ($question in $questions) {
    foreach ($mode in $Modes) {
        if ($completed.ContainsKey("$($question.id)/$mode")) { continue }
        $body = @{query = $question.query; availableOnly = ($question.availableOnly -eq $true); mode = $mode}
        if ($question.category) {
            $category = @($categories | Where-Object Name -CEQ $question.category)
            if ($category.Count -ne 1) { throw "Missing or ambiguous category for $($question.id)." }
            $body.categoryId = $category[0].id
        }
        $start = [DateTimeOffset]::UtcNow
        $timer = [Diagnostics.Stopwatch]::StartNew()
        $status = 0
        $parsed = $null
        $errorType = $null
        try {
            $response = Invoke-WebRequest "$originUrl/api/recommendations" -WebSession $session -Method Post `
                -ContentType 'application/json; charset=utf-8' -Body ($body | ConvertTo-Json -Compress) `
                -Headers $headers -TimeoutSec 80 -SkipHttpErrorCheck
            $status = [int]$response.StatusCode
            $parsed = $response.Content | ConvertFrom-Json
        } catch {
            $errorType = $_.Exception.GetType().Name
        } finally {
            $timer.Stop()
        }
        if ($status -in 401, 403, 429) { throw "Evaluation cannot continue after HTTP $status." }
        $items = @($parsed.items | Where-Object { $_ } |
            Select-Object title,direction,evidenceField,evidenceExcerpt,categoryId,stockAvailable)
        @{
            id = $question.id; mode = $mode; kind = $question.kind; startedUtc = $start.ToString('o')
            status = $status; elapsedMs = $timer.ElapsedMilliseconds; code = $parsed.code; error = $errorType
            matchMode = $parsed.matchMode; items = $items
            filterViolation = @($items | Where-Object {
                ($body.categoryId -and $_.categoryId -ne $body.categoryId) -or ($body.availableOnly -and $_.stockAvailable -le 0)
            }).Count -gt 0
        } | ConvertTo-Json -Depth 8 -Compress | Add-Content -LiteralPath $Output -Encoding utf8
        Write-Output ("{0} {1} HTTP {2} {3} ms" -f $question.id, $mode, $status, $timer.ElapsedMilliseconds)
    }
}
