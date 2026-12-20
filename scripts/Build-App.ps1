#requires -Version 7.3
<#
.SYNOPSIS
    Build and verify DroidDNS with the pinned Android tools.
.DESCRIPTION
    A debug APK can run diagnostics. A release must have a public certificate
    digest at compile time. Sign the unsigned result separately, see docs/BUILD.md.
#>
[CmdletBinding()]
param(
    [string] $Sdk = ($env:ANDROID_HOME ?? $env:ANDROID_SDK_ROOT ?? "$env:LOCALAPPDATA\Android\Sdk"),
    [string] $Jdk = $env:JAVA_HOME,
    [switch] $RebuildEngine,
    [switch] $Release,
    [ValidatePattern('^[0-9a-fA-F]{64}$')][string] $SignerSha256,
    [switch] $Offline
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
if (!$IsWindows) { throw 'The Android build scripts require Windows.' }
if (!$Jdk -or !(Test-Path -LiteralPath "$Jdk/bin/java.exe")) { throw 'Set JAVA_HOME to a JDK.' }
if ($Release -and !$SignerSha256) { throw 'Release requires -SignerSha256. See docs/BUILD.md.' }
if (!$Release -and $SignerSha256) { throw 'Use -Release with -SignerSha256.' }
if ($Offline -and $RebuildEngine) { throw 'Prepare the native binaries before an offline Android build.' }
$oldJava, $oldAndroid = $env:JAVA_HOME, $env:ANDROID_HOME
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    $env:JAVA_HOME = $Jdk
    $env:ANDROID_HOME = $Sdk
    if ($RebuildEngine) { & ./scripts/Build-Engine.ps1 -Sdk $Sdk }
    & ./scripts/Build-BindHelper.ps1 -Sdk $Sdk
    $deps = Get-Content -LiteralPath engine/DEPENDENCIES.json -Raw | ConvertFrom-Json
    if ($deps.binaries.Count -ne 3) { throw 'Expected three ABI pairs.' }
    foreach ($bin in $deps.binaries) {
        if ($bin.abi -cnotin 'arm64-v8a','armeabi-v7a','x86_64') { throw 'Unexpected ABI.' }
        $lib = "engine/libs/$($bin.abi)"
        if ((Get-FileHash -LiteralPath "$lib/libadguardhome.so").Hash -ne $bin.sha256 -or
            (Get-FileHash -LiteralPath "$lib/libdgbind.so").Hash -ne $bin.bindSha256) {
            throw "Check the inputs and the native inventory for $($bin.abi)."
        }
    }
    $tasks = @('--console=plain', ':app:testDebugUnitTest', ':app:lintDebug')
    if ($Offline) { $tasks += '--offline' }
    if ($Release) {
        $tasks += @("-PdroiddnsSignerSha256=$($SignerSha256.ToLowerInvariant())", ':app:assembleRelease', ':app:lintRelease')
        $variant = 'release'
    } else {
        $tasks += ':app:assembleDebug'
        $variant = 'debug'
    }
    & ./gradlew.bat @tasks
    $dir = "app/build/outputs/apk/$variant"
    $meta = Get-Content -Raw -LiteralPath "$dir/output-metadata.json" | ConvertFrom-Json
    if ($meta.applicationId -cne 'io.droiddns.app' -or $meta.elements.Count -ne 1 -or
        $meta.elements[0].outputFile -cnotin 'app-debug.apk','app-release-unsigned.apk') {
        throw 'Expected a single universal APK.'
    }
    $apk = "$dir/$($meta.elements[0].outputFile)"
    & ./engine/Verify-Apk.ps1 -Apk $apk
    Write-Output "APK: $apk"
} finally {
    $env:JAVA_HOME = $oldJava
    $env:ANDROID_HOME = $oldAndroid
    Pop-Location
}
