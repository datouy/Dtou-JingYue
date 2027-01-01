# One-command local quality gate. This never signs or publishes an artifact.
param()

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'version.ps1')
$version = Assert-DtouVersionConsistency $root

$savedClasspath = $env:CLASSPATH
$savedPath = $env:Path
try {
    # A machine-wide CLASSPATH or quoted PATH entry can be inherited by Gradle test workers
    # and turn into a bogus JUnit class name. Keep these overrides process-local.
    $env:CLASSPATH = ''
    $env:Path = (($env:Path -split ';' | Where-Object {
        $_ -and -not $_.Contains('"')
    }) -join ';')

    Push-Location $root
    try {
        & '.\gradlew.bat' `
            :nonroot:testDebugUnitTest `
            :nonroot:lintDebug `
            :nonroot:assembleDebug `
            :app:compileReleaseJavaWithJavac `
            :app:lintRelease `
            --no-daemon `
            --console=plain
        if ($LASTEXITCODE -ne 0) { throw "quality gate failed (exit $LASTEXITCODE)" }
    } finally {
        Pop-Location
    }
} finally {
    $env:CLASSPATH = $savedClasspath
    $env:Path = $savedPath
}

Write-Host "Quality gate passed for v$version."
