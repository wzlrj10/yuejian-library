param(
    [ValidatePattern('^[a-zA-Z0-9_.-]{1,32}$')]
    [string]$MySqlUser = 'root'
)

$ErrorActionPreference = 'Stop'
$envNames = 'LIBRARY_ADMIN_PASSWORD', 'LIBRARY_INITIAL_ACCOUNT_PASSWORD', 'LIBRARY_DB_USER',
    'LIBRARY_DB_PASSWORD', 'SPRING_DATASOURCE_USERNAME', 'SPRING_DATASOURCE_PASSWORD'
$savedEnv = @{}
foreach ($name in $envNames) { $savedEnv[$name] = [Environment]::GetEnvironmentVariable($name) }

function Read-LibraryPassword([string]$Label, [string]$DifferentFrom) {
    while ($true) {
        $secret = Read-Host $Label -AsSecureString
        $buffer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
        try {
            $password = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($buffer)
            if ($password.Length -lt 10 -or [string]::IsNullOrWhiteSpace($password)) {
                Write-Warning 'Use at least 10 characters. The password cannot be all whitespace.'
            } elseif ([Text.Encoding]::UTF8.GetByteCount($password) -gt 72) {
                Write-Warning 'The password cannot exceed 72 UTF-8 bytes.'
            } elseif ($password.Contains('${')) {
                Write-Warning 'The password cannot contain the sequence ${.'
            } elseif ($password -ceq $DifferentFrom) {
                Write-Warning 'The temporary password must differ from the website admin password.'
            } else {
                return $password
            }
        } finally {
            [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($buffer)
            $secret.Dispose()
        }
    }
}

Push-Location (Join-Path $PSScriptRoot '../..')
try {
    $jar = 'backend/target/campus-library-0.1.0-SNAPSHOT.jar'
    if (-not (Test-Path -LiteralPath $jar -PathType Leaf)) {
        throw 'The backend JAR is missing. Run mvn -f backend/pom.xml clean package from the project root first.'
    }
    $java = (Get-Command java -CommandType Application).Source
    $config = Join-Path (Get-Location).Path 'data/mysql-local.properties'

    Write-Host 'Choose two different website passwords: at least 10 characters, at most 72 UTF-8 bytes, and no ${ sequence.'
    $env:LIBRARY_ADMIN_PASSWORD = Read-LibraryPassword 'New website admin password'
    $env:LIBRARY_INITIAL_ACCOUNT_PASSWORD = Read-LibraryPassword 'New temporary password for students and librarians' `
        -DifferentFrom $env:LIBRARY_ADMIN_PASSWORD

    if (-not (Test-Path -LiteralPath $config)) {
        $mysql = 'C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe'
        if (-not (Test-Path -LiteralPath $mysql -PathType Leaf)) {
            $mysql = (Get-Command mysql -CommandType Application).Source
        }
        $setupSql = Get-Content -LiteralPath 'sql/mysql/00-create-database.sql' -Raw
        $sql = "SET SESSION generated_random_password_length = 32;`n$setupSql"
        Write-Host "Enter the existing MySQL password for $MySqlUser at the next prompt."
        $result = @(& $mysql --no-defaults --protocol=TCP --host=127.0.0.1 --port=3306 `
            "--user=$MySqlUser" --password --batch --raw --skip-column-names "--execute=$sql")
        $mysqlExit = $LASTEXITCODE
        $rows = @($result | Where-Object { $_.StartsWith("campus_library_app`t127.0.0.1`t") })
        if ($rows.Count -ne 1) {
            throw 'Could not create the project database account. No existing password was reset.'
        }
        $dbPassword = ($rows[0] -split "`t")[2]
        $propertiesPassword = ($dbPassword.ToCharArray() | ForEach-Object { '\u{0:x4}' -f [int]$_ }) -join ''
        [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($config)) | Out-Null
        $file = [IO.File]::Open($config, [IO.FileMode]::CreateNew)
        try {
            $identity = [Security.Principal.WindowsIdentity]::GetCurrent().User
            $acl = Get-Acl -LiteralPath $config
            $acl.SetAccessRuleProtection($true, $false)
            $acl.SetAccessRule([Security.AccessControl.FileSystemAccessRule]::new($identity, 'FullControl', 'Allow'))
            Set-Acl -LiteralPath $config -AclObject $acl
            $contents = [Text.Encoding]::ASCII.GetBytes("LIBRARY_DB_USER=campus_library_app`nLIBRARY_DB_PASSWORD=$propertiesPassword`n")
            $file.Write($contents, 0, $contents.Length)
        } finally {
            $file.Dispose()
        }
        if ($mysqlExit -ne 0) {
            throw 'The project connection was saved, but MySQL did not finish granting access. Fix the reported grants before importing.'
        }
    }

    # Keep this one-time import on the local project schema despite inherited database settings.
    Remove-Item Env:LIBRARY_DB_USER,Env:LIBRARY_DB_PASSWORD,Env:SPRING_DATASOURCE_USERNAME,Env:SPRING_DATASOURCE_PASSWORD -ErrorAction SilentlyContinue
    & $java -jar $jar --spring.profiles.active=mysql --spring.main.web-application-type=none `
        '--spring.datasource.url=jdbc:mysql://127.0.0.1:3306/campus_library?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true' `
        --library.import-catalog=sql/seed/catalog.json --library.import-actor=librarian --library.import-accounts=true
    if ($LASTEXITCODE -ne 0) {
        throw 'Import failed. Check the error above before retrying.'
    }
    Write-Host 'Import finished on 127.0.0.1:3306/campus_library.'
} finally {
    foreach ($name in $envNames) { [Environment]::SetEnvironmentVariable($name, $savedEnv[$name]) }
    Pop-Location
}
