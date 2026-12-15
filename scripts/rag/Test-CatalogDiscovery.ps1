param(
    [Parameter(Mandatory)][string]$Baseline,
    [Parameter(Mandatory)][string]$Discovery,
    [string]$Username = 'user01',
    [string]$Output
)

$ErrorActionPreference = 'Stop'
$questions = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'fixtures/catalog-discovery-eval.json') -Raw | ConvertFrom-Json -AsHashtable
$secret = if ($env:LIBRARY_EVAL_PASSWORD) {
    ConvertTo-SecureString $env:LIBRARY_EVAL_PASSWORD -AsPlainText -Force
} else { Read-Host 'Library student password' -AsSecureString }
$loginBody = @{username=$Username; password=[System.Net.NetworkCredential]::new('', $secret).Password}
$secret.Dispose()

function Test-Instance([string]$Origin) {
    if ($Origin -notmatch '^http://127\.0\.0\.1:\d{1,5}/?$') { throw 'Only loopback evaluation servers are supported.' }
    $Origin = $Origin.TrimEnd('/')
    $token = Invoke-RestMethod "$Origin/api/auth/csrf" -SessionVariable session -TimeoutSec 5
    $null = Invoke-WebRequest "$Origin/api/auth/login" -WebSession $session -Method Post -Body $loginBody -Headers @{$token.headerName=$token.token} -TimeoutSec 5
    $token = Invoke-RestMethod "$Origin/api/auth/csrf" -WebSession $session -TimeoutSec 5
    $categories = Invoke-RestMethod "$Origin/api/categories" -WebSession $session -TimeoutSec 5
    foreach ($question in $questions) {
        $body = @{query=$question.query;availableOnly=($question.availableOnly -eq $true)}
        if ($question.category) {
            $cat = @($categories | Where-Object Name -CEQ $question.category)
            if ($cat.Count -ne 1) { throw "Missing or ambiguous category for $($question.id)." }
            $body.categoryId = $cat[0].id
        }
        $timer = [Diagnostics.Stopwatch]::StartNew()
        $response = Invoke-WebRequest "$Origin/api/recommendations" -WebSession $session -Method Post -ContentType 'application/json; charset=utf-8' `
            -Body ($body | ConvertTo-Json -Compress) -Headers @{$token.headerName=$token.token} -TimeoutSec 40 -SkipHttpErrorCheck
        $timer.Stop()
        if ($response.StatusCode -eq 429) { throw 'Evaluation exceeded the instance request limit. Raise the limit on the evaluation instances only.' }
        $parsed = $response.Content | ConvertFrom-Json
        $items = @($parsed.items | Where-Object { $_ } | Select-Object title,direction,evidenceField,evidenceExcerpt,categoryId,stockAvailable)
        $bookTitles = @($items.title | Where-Object { $_ })
        $covered = @()
        if ($question.directions) {
            $covered = @($question.directions.Keys | Where-Object {
                $acceptable = $question.directions[$_]
                @($bookTitles | Where-Object { $_ -cin $acceptable }).Count -gt 0
            })
        }
        [pscustomobject]@{
            Id=$question.id; Kind=$question.kind; Status=[int]$response.StatusCode; Mode=$parsed.matchMode; Code=$parsed.code
            ElapsedMs=$timer.ElapsedMilliseconds; Titles=$bookTitles; Directions=@($covered)
            FirstHit=($bookTitles.Count -gt 0 -and $bookTitles[0] -cin $question.targets)
            FilterViolation=(@($items | Where-Object { ($body.categoryId -and $_.categoryId -ne $body.categoryId) -or ($body.availableOnly -and $_.stockAvailable -le 0) }).Count -gt 0)
            Items=$items
        }
    }
}

try {
    $off = @(Test-Instance $Baseline)
    $on = @(Test-Instance $Discovery)
} finally {
    $loginBody.Clear()
}
if ($Output) { @{Baseline=$off;Discovery=$on} | ConvertTo-Json -Depth 9 | Set-Content -LiteralPath $Output -Encoding utf8 }
for ($i=0;$i -lt $off.Count;$i++) {
    [pscustomobject]@{
        Id=$off[$i].Id; Kind=$off[$i].Kind
        Baseline=($off[$i].Titles -join ' / '); Discovery=($on[$i].Titles -join ' / ')
        Coverage="$($off[$i].Directions.Count) → $($on[$i].Directions.Count)"
        FirstHit="$($off[$i].FirstHit) → $($on[$i].FirstHit)"
        Modes="$($off[$i].Mode) → $($on[$i].Mode)"
        Ms="$($off[$i].ElapsedMs) → $($on[$i].ElapsedMs)"
    }
} 
