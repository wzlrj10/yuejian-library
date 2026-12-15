$ErrorActionPreference = 'Stop'

$projectRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$target = Join-Path $projectRoot 'backend/target'
$artifact = Join-Path $target 'campus-library-0.1.0-SNAPSHOT.jar'
if (-not (Test-Path -LiteralPath $artifact -PathType Leaf)) {
    throw 'Build the project JAR with JDK 17 before generating account hashes.'
}

$archive = [IO.Compression.ZipFile]::OpenRead($artifact)
try {
    $dependencies = @($archive.Entries | Where-Object {
        $_.FullName -match '^BOOT-INF/lib/(spring-security-crypto|spring-jcl)-[^/]+\.jar$'
    })
    if ($dependencies.Count -ne 2) {
        throw 'The project JAR does not contain both BCrypt dependencies.'
    }

    $lib = [IO.Directory]::CreateDirectory((Join-Path $target 'account-hash-libs'))
    $jars = foreach ($dependency in $dependencies) {
        $path = Join-Path $lib.FullName $dependency.Name
        [IO.Compression.ZipFileExtensions]::ExtractToFile($dependency, $path, $true)
        $path
    }
} finally {
    $archive.Dispose()
}

& java --class-path ($jars -join [IO.Path]::PathSeparator) (Join-Path $PSScriptRoot 'AccountHashes.java')
exit $LASTEXITCODE
