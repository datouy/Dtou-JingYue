# One-command local quality gate. This never signs or publishes an artifact.
param()

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'version.ps1')
$version = Assert-DtouVersionConsistency $root

# build-nonroot.ps1 copies these files into the APK. Fail the local quality gate if
# the checked-in assets drifted from their canonical lists before Gradle is invoked.
$assetPairs = @(
    @('android\rethinkdns-domains.txt', 'nonroot\src\main\assets\blocklist-base.txt'),
    @('android\domains-extended.txt', 'nonroot\src\main\assets\blocklist-extended.txt')
)
foreach ($pair in $assetPairs) {
    $source = Join-Path $root $pair[0]
    $asset = Join-Path $root $pair[1]
    if (-not (Test-Path -LiteralPath $source) -or -not (Test-Path -LiteralPath $asset)) {
        throw "missing rule list: $source or $asset"
    }
    $sourceHash = (Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash
    $assetHash = (Get-FileHash -LiteralPath $asset -Algorithm SHA256).Hash
    if ($sourceHash -ne $assetHash) {
        throw "rule asset drift: $($pair[1]) does not match $($pair[0])"
    }
}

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
