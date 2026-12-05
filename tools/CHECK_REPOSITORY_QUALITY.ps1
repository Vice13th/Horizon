param(
    [string]$ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $ProjectRoot).Path
function Get-RepoPath([string]$RelativePath) {
    $relative = $RelativePath.Replace('/', [IO.Path]::DirectorySeparatorChar).Replace('\', [IO.Path]::DirectorySeparatorChar)
    return Join-Path $root $relative
}
$failures = [System.Collections.Generic.List[string]]::new()
$warnings = [System.Collections.Generic.List[string]]::new()

function Add-Failure([string]$Message) { $script:failures.Add($Message) }
function Add-Warning([string]$Message) { $script:warnings.Add($Message) }

Push-Location $root
try {
    $tracked = @(& git -C $root ls-files)
    if ($LASTEXITCODE -ne 0) { throw 'git ls-files failed.' }

    $activeDocs = @($tracked | Where-Object {
        $_ -match '\.md$' -and
        $_ -notmatch '(^|/)(history/|docs/history/|docs/checkpoint/|docs/v2/source-baseline/)' -and
        $_ -notmatch '(^|/)LICENSE(\.|$)'
    })

    # Historical provenance must not be discovered as an active nested agent contract.
    if ($tracked -contains 'docs/v2/source-baseline/AGENTS.md') {
        Add-Failure 'Archived V1 source-baseline AGENTS.md must be named AGENTS.md.archive so it cannot conflict with root V2 guidance.'
    }

    $buildGuidePath = Get-RepoPath 'docs/BUILD_AND_DEVICE_VALIDATION.md'
    if (Test-Path -LiteralPath $buildGuidePath -PathType Leaf) {
        $buildGuideText = Get-Content -LiteralPath $buildGuidePath -Raw
        if ($buildGuideText -notmatch 'Debug application ID:.*horizon\.observatory\.v2\.debug') {
            Add-Failure 'Current build/device procedure does not declare the Horizon Observatory 2 debug application ID.'
        }
        if ($buildGuideText -match 'pm path horizon\.observatory\.debug(\s|$)|am start -n horizon\.observatory\.debug/') {
            Add-Failure 'Current build/device procedure contains a legacy V1 package command.'
        }
    }

    $deviceCheckPath = Get-RepoPath 'scripts/VERIFY_A07.ps1'
    if (Test-Path -LiteralPath $deviceCheckPath -PathType Leaf) {
        $deviceCheckText = Get-Content -LiteralPath $deviceCheckPath -Raw
        if ($deviceCheckText -notmatch 'app\\build\\outputs\\apk\\primary\\debug\\app-primary-debug\.apk') {
            Add-Failure 'VERIFY_A07.ps1 must use the canonical primary debug APK path.'
        }
        if ($deviceCheckText -notmatch 'horizon\.observatory\.v2\.debug') {
            Add-Failure 'VERIFY_A07.ps1 must validate/use the Horizon Observatory 2 debug application ID.'
        }
        $legacyDebugApkPath = 'app\build\outputs\apk' + '\debug\app-debug.apk'
        $legacyV1Package = 'horizon.observatory' + '.debug'
        $legacyDevicePattern = [regex]::Escape($legacyDebugApkPath) + '|pm path ' + [regex]::Escape($legacyV1Package) + '(\s|$)'
        if ($deviceCheckText -match $legacyDevicePattern) {
            Add-Failure 'VERIFY_A07.ps1 contains a legacy V1 APK path or package command.'
        }
    }

    $legacyTaskPattern = '(?i)(?<![A-Za-z0-9:])testDebugUnitTest(?![A-Za-z0-9])|(?<![A-Za-z0-9:])assembleDebug(?![A-Za-z0-9])|:app:testDebugUnitTest|:app:assembleDebug|:app:testParallelDebugUnitTest|:app:assembleParallelDebug|:app:testT1DebugUnitTest|:app:assembleT1Debug|:app:testTsDebugUnitTest|:app:assembleTsDebug'
    # Guard the matcher itself against the qualified-task regression that prompted this check.
    $legacyTaskPatternCases = @(
        @{ Label = 'qualified retired app test task'; Text = ':app:testDebugUnitTest'; Expected = $true }
        @{ Label = 'qualified retired app assembly task'; Text = ':app:assembleDebug'; Expected = $true }
        @{ Label = 'unqualified retired app test task'; Text = 'testDebugUnitTest'; Expected = $true }
        @{ Label = 'unqualified retired app assembly task'; Text = 'assembleDebug'; Expected = $true }
        @{ Label = 'allowed bridge module test task'; Text = ':orbitcore-bridge:testDebugUnitTest'; Expected = $false }
        @{ Label = 'canonical primary app test task'; Text = ':app:testPrimaryDebugUnitTest'; Expected = $false }
        @{ Label = 'canonical primary app assembly task'; Text = ':app:assemblePrimaryDebug'; Expected = $false }
    )
    foreach ($case in $legacyTaskPatternCases) {
        $actual = $case.Text -match $legacyTaskPattern
        if ($actual -ne $case.Expected) {
            Add-Failure "Legacy-task matcher regression ($($case.Label)): '$($case.Text)' expected match=$($case.Expected), got $actual."
        }
    }
    foreach ($path in $tracked) {
        if ($path -match '(^|/)docs/history/|^docs/checkpoint/.*\.patch$|\.csv$|\.json$|\.ndjson$|\.zip$|\.png$|\.jpg$') { continue }
        if ($path -notmatch '\.(md|ps1|sh|bat|cmd|yml|yaml|kts|gradle|properties|txt)$') { continue }
        $full = Get-RepoPath $path
        if (-not (Test-Path -LiteralPath $full -PathType Leaf)) { continue }
        $text = Get-Content -LiteralPath $full -Raw
        $operationalDocOrScript = $path -match '^scripts/.*\.ps1$|^tools/.*\.ps1$|^docs/patches/.*\.ps1$|^\.github/.*\.(yml|yaml)$|^(CONTRIBUTING|AGENTS|HANDOFF_MASTER|ENGINEERING_STATUS|README)\.md$|^docs/(BUILD.*|README|VERIFICATION_MATRIX_CURRENT)\.md$'
        if ($operationalDocOrScript -and $path -ne 'tools/CHECK_REPOSITORY_QUALITY.ps1') {
            foreach ($line in ($text -split "`r?`n")) {
                if ($line -match $legacyTaskPattern -and $line -notmatch '(?i)do not use|retired|not use|historical|example only|legacy|intentionally rejects|audit.*(generic|obsolete)') {
                    Add-Failure "$path contains a likely stale generic or retired Gradle task command: $($line.Trim())"
                }
            }
        }
    }

    foreach ($path in $activeDocs) {
        $full = Get-RepoPath $path
        if (-not (Test-Path -LiteralPath $full -PathType Leaf)) { continue }
        $text = Get-Content -LiteralPath $full -Raw
        $links = [regex]::Matches($text, '!{0,1}\[[^\]]*\]\((?<target>[^)]+)\)')
        foreach ($link in $links) {
            $target = $link.Groups['target'].Value.Trim().Split(' ')[0].Trim('<','>')
            if (-not $target -or $target.StartsWith('#') -or $target -match '^(?i)(https?://|mailto:|data:|tel:)') { continue }
            $targetPath = ($target.Split('#')[0]).Split('?')[0]
            if (-not $targetPath) { continue }
            $relativeTarget = $targetPath.Replace('/', [IO.Path]::DirectorySeparatorChar).Replace('\', [IO.Path]::DirectorySeparatorChar)
            $resolved = [IO.Path]::GetFullPath((Join-Path (Split-Path $full -Parent) $relativeTarget))
            if (-not (Test-Path -LiteralPath $resolved)) { Add-Failure "$path has a broken relative Markdown link: $target" }
        }
    }

    $result = [ordered]@{
        schemaVersion = 1
        result = if ($failures.Count -eq 0) { 'PASS' } else { 'FAIL' }
        projectRoot = $root
        trackedFiles = $tracked.Count
        activeMarkdownFiles = $activeDocs.Count
        failures = @($failures)
        warnings = @($warnings)
        scope = 'Static repository consistency only; does not establish scientific correctness, device coverage, migration compatibility, production signing, or reproducibility.'
    }
    $outDir = Get-RepoPath 'build/quality'
    New-Item -ItemType Directory -Path $outDir -Force | Out-Null
    $jsonPath = Join-Path $outDir 'repository-quality.json'
    $result | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $jsonPath -Encoding utf8
    Write-Output ($result | ConvertTo-Json -Depth 5)
    if ($failures.Count -gt 0) { exit 2 }
}
finally { Pop-Location }
