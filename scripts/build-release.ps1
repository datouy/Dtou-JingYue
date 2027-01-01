# Build all Android/iPhone artifacts and assemble one Chinese-friendly release bundle.
param(
    [string]$Version = ''
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'version.ps1')
$canonicalVersion = Assert-DtouVersionConsistency $root
Assert-DtouRequestedVersion $Version $canonicalVersion
$Version = $canonicalVersion

& (Join-Path $root 'scripts\build.ps1')
& (Join-Path $root 'scripts\build-nonroot.ps1') -Version $Version
& (Join-Path $root 'ios\build-ios.ps1') -Version $Version
& (Join-Path $root 'android\build-android-nonroot.ps1') -Version $Version

$dist = Join-Path $root 'dist'
$artifacts = @(
    @{ Src = "DtouJingYue-v$Version.apk"; Dst = "Android-Root-LSPosed-DtouJingYue-v$Version.apk" },
    @{ Src = "DtouJingYue-NoRoot-v$Version.apk"; Dst = "Android-NoRoot-DtouJingYue-v$Version.apk" },
    @{ Src = "DtouJingYue-iOS-v$Version.zip"; Dst = "iPhone-DtouJingYue-v$Version.zip" },
    @{ Src = 'DtouJingYue-AdGuard-DNS.mobileconfig'; Dst = 'iPhone-AdGuard-DNS.mobileconfig' },
    @{ Src = "DtouJingYue-Android-NoRoot-v$Version.zip"; Dst = "Android-ManualRules-DtouJingYue-v$Version.zip" }
)
foreach ($artifact in $artifacts) {
    $src = Join-Path $dist $artifact.Src
    if (-not (Test-Path -LiteralPath $src)) { throw "missing release artifact: $src" }
}

$tempRoot = [System.IO.Path]::GetFullPath([System.IO.Path]::GetTempPath())
$staging = [System.IO.Path]::GetFullPath((Join-Path $tempRoot ('dtou-release-' + [guid]::NewGuid().ToString('N'))))
if (-not $staging.StartsWith($tempRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
    throw 'unsafe staging path'
}
New-Item -ItemType Directory -Force -Path $staging | Out-Null

try {
    $guide = Join-Path $root 'docs\START_HERE_CN.md'
    if (-not (Test-Path -LiteralPath $guide)) { throw "missing guide: $guide" }
    Copy-Item -LiteralPath $guide -Destination (Join-Path $staging '先看我-安装指南.md')

    $sums = New-Object System.Collections.Generic.List[string]
    foreach ($artifact in $artifacts) {
        $src = Join-Path $dist $artifact.Src
        $dst = Join-Path $staging $artifact.Dst
        Copy-Item -LiteralPath $src -Destination $dst
        $hash = (Get-FileHash -LiteralPath $dst -Algorithm SHA256).Hash.ToLowerInvariant()
        $sums.Add("$hash  $($artifact.Dst)")
    }
    $sums | Set-Content -LiteralPath (Join-Path $staging 'SHA256SUMS-All.txt') -Encoding ASCII

    $bundle = Join-Path $dist "DtouJingYue-Release-v$Version.zip"
    Compress-Archive -Path (Join-Path $staging '*') -DestinationPath $bundle -Force

    $allSums = New-Object System.Collections.Generic.List[string]
    $allSums.Add("$((Get-FileHash -LiteralPath $bundle -Algorithm SHA256).Hash.ToLowerInvariant())  $(Split-Path -Leaf $bundle)")
    foreach ($artifact in $artifacts) {
        $src = Join-Path $dist $artifact.Src
        # The top-level manifest must name files that actually exist next to it. The manifest
        # inside the ZIP deliberately uses the renamed names in that bundle.
        $allSums.Add("$((Get-FileHash -LiteralPath $src -Algorithm SHA256).Hash.ToLowerInvariant())  $($artifact.Src)")
    }
    $allSums | Set-Content -LiteralPath (Join-Path $dist 'SHA256SUMS-All.txt') -Encoding ASCII
} finally {
    if ((Test-Path -LiteralPath $staging) -and
        $staging.StartsWith($tempRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
        Remove-Item -LiteralPath $staging -Recurse -Force
    }
}

Write-Host "Release bundle: $bundle"
