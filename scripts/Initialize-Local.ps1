# Creates credentials only for this local Docker Compose project.
param([switch]$Sandbox)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$target = Join-Path $repo '.env'

function New-LocalPassword {
    $bytes = New-Object byte[] 32
    $generator = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $generator.GetBytes($bytes)
        return [Convert]::ToBase64String($bytes)
    } finally {
        $generator.Dispose()
    }
}

if (Test-Path -LiteralPath $target) {
    Write-Host 'Local .env already exists. Keeping its credentials.'
    return
}

$webPort = 5180
$dbPort = 55432
if ($Sandbox) {
    $webPort = 55180
    $dbPort = 55542
}

$lines = @(
    "VERIFI_DB_PASSWORD=$(New-LocalPassword)"
    'VERIFI_DEMO_ENABLED=true'
    "VERIFI_SANDBOX_ENABLED=$($Sandbox.IsPresent.ToString().ToLowerInvariant())"
    'VERIFI_DEMO_EMAIL=operator@example.test'
    "VERIFI_DEMO_PASSWORD=$(New-LocalPassword)"
    "VERIFI_WEB_PORT=$webPort"
    "VERIFI_DB_PORT=$dbPort"
)

if ($Sandbox) {
    # Compose namespaces its containers and database volume by project name.
    $lines += "COMPOSE_PROJECT_NAME=verifi-sandbox-$([Guid]::NewGuid().ToString('N'))"
}

# CreateNew prevents a second simultaneous invocation from replacing credentials.
$stream = [IO.File]::Open($target, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
try {
    $bytes = [Text.Encoding]::UTF8.GetBytes(($lines -join [char]10) + [char]10)
    $stream.Write($bytes, 0, $bytes.Length)
} finally {
    $stream.Dispose()
}
Write-Host 'Created .env for local development. Use VERIFI_DEMO_EMAIL and VERIFI_DEMO_PASSWORD to sign in.'
