[CmdletBinding()]
param(
    [string]$ModelRoot = 'D:\LocalModels',
    [ValidateRange(1024, 65535)][int]$Port = 18081,
    [ValidateRange(1, 86400)][int]$IdleSeconds = 60,
    [ValidateRange(1, 2147483647)][int]$BackendProcessId
)

$ErrorActionPreference = 'Stop'
$backend = $null
if ($PSBoundParameters.ContainsKey('BackendProcessId')) {
    $backend = Get-Process -Id $BackendProcessId -ErrorAction SilentlyContinue
    if (-not $backend) { return }
    # Keep a handle to this backend so the watcher survives an abrupt exit and cannot follow a reused PID.
    $null = $backend.Handle
}
$server = (Get-Item -LiteralPath (Join-Path $ModelRoot 'llama.cpp\llama-server.exe')).FullName
$model = (Get-Item -LiteralPath (Join-Path $ModelRoot 'Qwen3.5-4B\Qwen3.5-4B-Q4_K_M.gguf')).FullName
$origin = "http://127.0.0.1:$Port"
$alias = 'qwen3.5-4b'
$listeners = @(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue)
if ($listeners.Count -gt 0) {
    foreach ($listener in $listeners) {
        $owner = Get-Process -Id $listener.OwningProcess
        if ($listener.LocalAddress -ne '127.0.0.1' -or $owner.Path -ne $server) {
            throw "Port $Port is already in use. Choose an unused port and update the Chat URL."
        }
    }
    $models = Invoke-RestMethod "$origin/v1/models" -TimeoutSec 4
    if ($alias -notin $models.data.id) { throw "The existing server on port $Port is not serving $alias." }
    Write-Output "Local Chat is already running: $origin/v1 ($alias)."
    return
}

$repo = Resolve-Path (Join-Path $PSScriptRoot '..\..')
$logs = Join-Path $repo 'data\logs'
New-Item -Path $logs -ItemType Directory -Force | Out-Null
$argsList = @(
    '--model', ('"{0}"' -f $model), '--alias', $alias,
    '--host', '127.0.0.1', '--port', $Port,
    '--ctx-size', '4096', '--parallel', '1', '--n-gpu-layers', 'all',
    '--reasoning', 'off', '--temp', '0.2', '--sleep-idle-seconds', $IdleSeconds,
    '--offline', '--no-ui', '--no-slots', '--cors-origins', 'localhost', '--no-warmup'
)
$process = $null
$ready = $false
try {
    if ($backend -and $backend.HasExited) { return }
    $process = Start-Process -FilePath $server -ArgumentList $argsList -WorkingDirectory (Split-Path -Parent $server) `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $logs "llama-chat-$Port.log") `
        -RedirectStandardError (Join-Path $logs "llama-chat-$Port.err.log")
    $deadline = [DateTime]::UtcNow.AddSeconds(45)
    do {
        if ($backend -and $backend.HasExited) { return }
        if ($process.HasExited) { break }
        try {
            $health = Invoke-RestMethod "$origin/health" -TimeoutSec 2
            $ready = $health.status -eq 'ok'
        } catch {
            # The model server can refuse requests while loading.
        }
        if (-not $ready) { Start-Sleep -Milliseconds 500 }
    } while (-not $ready -and [DateTime]::UtcNow -lt $deadline)
    if (-not $ready) { throw "Local Chat did not become ready. See data/logs/llama-chat-$Port.err.log." }

    Write-Output "Local Chat is ready: $origin/v1 ($alias; PID $($process.Id); idle sleep after ${IdleSeconds}s)."
    if ($backend) {
        while (-not $backend.WaitForExit(500)) {
            if ($process.HasExited) { throw "Local Chat exited. See data/logs/llama-chat-$Port.err.log." }
        }
    }
} finally {
    if ($process -and ($backend -or -not $ready) -and -not $process.HasExited) {
        try { $process.Kill() } catch [System.InvalidOperationException] {
            if (-not $process.HasExited) { throw }
        }
        $null = $process.WaitForExit(5000)
    }
}
