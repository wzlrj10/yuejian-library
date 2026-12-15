[CmdletBinding()]
param(
    [string]$Model = 'qwen3.7-text-embedding-flash',
    [ValidateRange(1, 4096)]
    [int]$Dimensions = 1024
)

$ErrorActionPreference = 'Stop'
$apiKey = if ($env:DASHSCOPE_API_KEY) {
    $env:DASHSCOPE_API_KEY | ConvertTo-SecureString -AsPlainText -Force
} else {
    Read-Host 'Qwen AI pay-as-you-go API key' -AsSecureString
}
if (!$apiKey -or $apiKey.Length -eq 0) {
    throw 'A Qwen AI API key is required.'
}

$payload = @{
    model = $Model
    input = @{ texts = @('Campus library semantic search test') }
    parameters = @{ text_type = 'query'; dimension = $Dimensions }
} | ConvertTo-Json -Depth 4 -Compress

$endpoint = 'https://maas.qianwenaiapi.com/api/v1/services/embeddings/text-embedding/text-embedding'
$result = Invoke-RestMethod -Uri $endpoint -Method Post -Authentication Bearer -Token $apiKey `
    -ContentType 'application/json; charset=utf-8' -Body $payload -TimeoutSec 30 -MaximumRedirection 0 `
    -SkipHttpErrorCheck -StatusCodeVariable status

if ($status -ne 200 -or $result.code) {
    $code = if ($result.code -cmatch '^[A-Za-z][A-Za-z0-9_.-]{0,80}$' -and $result.code -notmatch '^sk-') {
        " ($($result.code))"
    }
    throw "Qwen embedding request failed: HTTP $status$code"
}

$embeddings = $result.output.embeddings
$item = $embeddings | Select-Object -First 1
$index = $item.text_index ?? $item.index
$reportedIndex = if ($index -is [int] -or $index -is [long]) { $index } else { 'missing or invalid' }
$reportedDimensions = if ($item.embedding -is [array]) { $item.embedding.Count } else { 0 }

if ($embeddings.Count -ne 1 -or $reportedIndex -ne 0 -or $reportedDimensions -ne $Dimensions) {
    throw "HTTP $status. Expected 1 vector (index 0, $Dimensions dimensions). Received $($embeddings.Count) vector(s) (first index: $reportedIndex, dimensions: $reportedDimensions)."
}

[pscustomobject]@{ Status = $status; Model = $Model; Dimensions = $reportedDimensions }
