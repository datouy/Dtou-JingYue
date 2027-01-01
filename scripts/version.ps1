function Get-DtouCanonicalVersion([string]$Root) {
    $moduleProp = Join-Path $Root 'app\src\main\resources\META-INF\xposed\module.prop'
    if (-not (Test-Path -LiteralPath $moduleProp)) { throw "missing module.prop: $moduleProp" }
    $line = Get-Content -LiteralPath $moduleProp -Encoding UTF8 |
        Where-Object { $_ -match '^version=' } | Select-Object -First 1
    if (-not $line) { throw 'module.prop has no version=' }
    $version = ($line -replace '^version=v?', '').Trim()
    if ($version -notmatch '^\d+\.\d+\.\d+(?:[-+][0-9A-Za-z.-]+)?$') {
        throw "invalid project version in module.prop: $version"
    }
    return $version
}

function Read-DtouGradleField([string]$Path, [string]$Pattern) {
    if (-not (Test-Path -LiteralPath $Path)) { throw "missing build file: $Path" }
    $text = Get-Content -LiteralPath $Path -Raw -Encoding UTF8
    $match = [regex]::Match($text, $Pattern, [System.Text.RegularExpressions.RegexOptions]::Multiline)
    if (-not $match.Success -or -not $match.Groups[1].Success) {
        throw "missing version field in $Path ($Pattern)"
    }
    return $match.Groups[1].Value
}

function Assert-DtouVersionConsistency([string]$Root) {
    $canonical = Get-DtouCanonicalVersion $Root
    $moduleProp = Join-Path $Root 'app\src\main\resources\META-INF\xposed\module.prop'
    $appGradle = Join-Path $Root 'app\build.gradle.kts'
    $nonrootGradle = Join-Path $Root 'nonroot\build.gradle.kts'

    $moduleCode = Read-DtouGradleField $moduleProp '^versionCode=(\d+)\s*$'
    $appVersion = Read-DtouGradleField $appGradle 'versionName\s*=\s*"([^"]+)"'
    $appCode = Read-DtouGradleField $appGradle 'versionCode\s*=\s*(\d+)'
    $nonrootVersion = Read-DtouGradleField $nonrootGradle 'versionName\s*=\s*"([^"]+)"'
    $nonrootCode = Read-DtouGradleField $nonrootGradle 'versionCode\s*=\s*(\d+)'

    if ($appVersion -ne $canonical) {
        throw "version mismatch: module.prop=$canonical app/build.gradle.kts=$appVersion"
    }
    if ($nonrootVersion -ne $canonical) {
        throw "version mismatch: module.prop=$canonical nonroot/build.gradle.kts=$nonrootVersion"
    }
    if ($appCode -ne $moduleCode) {
        throw "root versionCode mismatch: module.prop=$moduleCode app/build.gradle.kts=$appCode"
    }
    if ([int]$nonrootCode -lt 1) { throw "invalid nonroot versionCode: $nonrootCode" }
    return $canonical
}

function Assert-DtouRequestedVersion([string]$Requested, [string]$Canonical) {
    if ([string]::IsNullOrWhiteSpace($Requested)) { return }
    $normalized = $Requested.Trim().TrimStart('v')
    if ($normalized -ne $Canonical) {
        throw "refusing to label an artifact v${normalized}: project version is $Canonical"
    }
}
