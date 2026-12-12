$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$jar = 'pingboard.jar'
if (-not (Test-Path -LiteralPath $jar)) {
    & .\gradlew.bat bootJar --no-daemon
    if ($LASTEXITCODE -ne 0) { throw 'Build failed' }
    $jar = 'build\libs\pingboard.jar'
}
$old = $env:PINGBOARD_OPERATOR_PASSWORD
try {
    if (-not $old) {
        $secret = Read-Host -Prompt 'Choose an operator password (12+ characters, up to 72 UTF-8 bytes)' -AsSecureString
        $env:PINGBOARD_OPERATOR_PASSWORD = [System.Net.NetworkCredential]::new('', $secret).Password
    }
    $port = if ($env:PORT) { $env:PORT } else { '8080' }
    $user = if ($env:PINGBOARD_OPERATOR_USERNAME) { $env:PINGBOARD_OPERATOR_USERNAME } else { 'operator' }
    Write-Host "PingBoard  http://localhost:$port  /  $user"
    & java -jar $jar
    if ($LASTEXITCODE -ne 0) { throw 'Server failed to start' }
}
finally {
    $env:PINGBOARD_OPERATOR_PASSWORD = $old
}
