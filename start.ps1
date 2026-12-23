$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$dockerCommand = Get-Command docker -ErrorAction SilentlyContinue
$dockerExecutable = if ($dockerCommand) { $dockerCommand.Source } else { $null }
if (-not $dockerExecutable) {
    foreach ($candidate in @("$env:LOCALAPPDATA\Programs\DockerDesktop\resources\bin\docker.exe", "$env:ProgramFiles\Docker\Docker\resources\bin\docker.exe")) {
        if (Test-Path -LiteralPath $candidate) { $dockerExecutable = $candidate; break }
    }
}
if (-not $dockerExecutable) { throw 'Please install Docker Desktop first.' }
& $dockerExecutable info *> $null
if ($LASTEXITCODE -ne 0) { throw 'Please start Docker Desktop first.' }
if (-not (Test-Path -LiteralPath '.env')) { Copy-Item -LiteralPath '.env.example' -Destination '.env' }
& $dockerExecutable compose up --build -d --wait --wait-timeout 600
if ($LASTEXITCODE -ne 0) { throw 'Startup failed. Run docker compose logs to inspect the error.' }
Write-Host 'Ready: http://127.0.0.1:18080 (or WEB_PORT from .env)'
Write-Host 'See .env for the local login.'
