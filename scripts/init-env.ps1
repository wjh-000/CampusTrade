# Generate independent local Docker secrets once. Never overwrite an existing .env.
$ErrorActionPreference = "Stop"
$target = Join-Path (Split-Path -Parent $PSScriptRoot) ".env"
if (Test-Path -LiteralPath $target) { throw ".env already exists" }
$generator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $lines = foreach ($key in "DB_PASSWORD","MYSQL_ROOT_PASSWORD","REDIS_PASSWORD","JWT_SECRET","ADMIN_PASSWORD") {
        $buffer = New-Object byte[] 32
        $generator.GetBytes($buffer)
        "$key=$([Convert]::ToBase64String($buffer))"
    }
    $lines | Set-Content -LiteralPath $target -Encoding Ascii
} finally {
    $generator.Dispose()
}
Write-Host "Created .env. Read ADMIN_PASSWORD locally for first login."
