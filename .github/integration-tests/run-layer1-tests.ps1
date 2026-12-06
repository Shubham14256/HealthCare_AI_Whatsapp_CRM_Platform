$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$serviceDirectory = Join-Path $repoRoot 'shubhstra-reminder-service'
$testExit = 1

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    Write-Host 'ERROR: Docker is not installed or is not on PATH.'
    Write-Host '❌ Layer 1 integration tests FAILED'
    exit 1
}

docker info 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) {
    Write-Host 'ERROR: Docker daemon is not running.'
    Write-Host '❌ Layer 1 integration tests FAILED'
    exit 1
}

if (-not (Get-Command mvn -ErrorAction SilentlyContinue)) {
    Write-Host 'ERROR: Maven is not installed or is not on PATH.'
    Write-Host '❌ Layer 1 integration tests FAILED'
    exit 1
}

Push-Location $serviceDirectory
try {
    mvn -B -Pintegration-tests test-compile failsafe:integration-test failsafe:verify
    $testExit = $LASTEXITCODE
}
finally {
    Pop-Location
}

if ($testExit -eq 0) {
    Write-Host '✅ Layer 1 integration tests PASSED'
}
else {
    Write-Host '❌ Layer 1 integration tests FAILED'
}
exit $testExit
