#requires -Version 7.3
<#
.SYNOPSIS
    Prüft die lokal signierte DroidDNS-Universal-APK ohne Build, Netzwerk oder Gerät.
.DESCRIPTION
    Ohne -Apk gilt der einzige Universal-Release aus artifacts/SHA256SUMS samt Hash.
    Mit -Apk kann die fertige Datei schon vor Erzeugung der Prüfsummen geprüft werden.
    Erforderlich sind die Android Build-Tools 36.0.0, Java und die sechs aktuellen
    Binärdateien. Paket-ID, Signatur und Größenlimit gelten auch mit -Apk.
    Eine statische Prüfung ersetzt keinen Laufzeittest auf Android.
.EXAMPLE
    ./scripts/Test-UniversalApk.ps1 -SignerSha256 $fingerprint -Verbose
.EXAMPLE
    ./scripts/Test-UniversalApk.ps1 -SignerSha256 $fingerprint -Apk $apk
#>
[CmdletBinding()]
param(
    [Parameter(Position=0)][ValidateNotNullOrEmpty()][string] $Apk,
    [Parameter(Mandatory)][ValidatePattern('^[0-9a-fA-F]{64}$')][string] $SignerSha256,
    [string] $Sdk = ($env:ANDROID_HOME ?? $env:ANDROID_SDK_ROOT ?? "$env:LOCALAPPDATA\Android\Sdk"),
    [string] $Jdk = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = Split-Path -Parent $PSScriptRoot
$tools = Join-Path $Sdk 'build-tools/36.0.0'
$abis = 'arm64-v8a','armeabi-v7a','x86_64'
if (!$Jdk) { throw 'JAVA_HOME fehlt.' }
$expectedSigner = $SignerSha256.ToLowerInvariant()
$sizeLimit = 100000000

function Read-ElfLoads([IO.Compression.ZipArchiveEntry] $Entry, [string] $Abi) {
    $name = $Entry.FullName
    $machine = @{'arm64-v8a'=183; 'armeabi-v7a'=40; 'x86_64'=62}[$Abi]
    $wide = $Abi -cne 'armeabi-v7a'
    $class, $headerSize, $phSize, $page = if ($wide) { 2,64,56,16384 } else { 1,52,32,4096 }
    $stream = $Entry.Open()
    try {
        # Nur Header und Programmtabelle lesen, keine APK-Dateien extrahieren.
        $header = [byte[]]::new($headerSize)
        $stream.ReadExactly($header, 0, $headerSize)
        if ([BitConverter]::ToUInt32($header,0) -ne 0x464c457f -or
            $header[4] -ne $class -or $header[5] -ne 1 -or $header[6] -ne 1 -or
            [BitConverter]::ToUInt16($header,16) -ne 3 -or
            [BitConverter]::ToUInt16($header,18) -ne $machine -or
            [BitConverter]::ToUInt32($header,20) -ne 1) {
            throw "Ungültiger ELF-Header oder falsche Architektur in $name"
        }
        if ($wide) {
            $phOff = [BitConverter]::ToUInt64($header,32)
            $sizeField = 52
        } else {
            $phOff = [BitConverter]::ToUInt32($header,28)
            $sizeField = 40
        }
        $count = [BitConverter]::ToUInt16($header, $sizeField + 4)
        if ([BitConverter]::ToUInt16($header,$sizeField) -ne $headerSize -or
            [BitConverter]::ToUInt16($header,$sizeField + 2) -ne $phSize -or
            $count -notin 1..256 -or $phOff -lt $headerSize -or $phOff -gt 1MB -or
            $phOff + $count * $phSize -gt $Entry.Length) {
            throw "Ungültige ELF-Programmtabelle in $name"
        }
        $gap = [int]$phOff - $headerSize
        if ($gap) { $stream.ReadExactly([byte[]]::new($gap),0,$gap) }
        $ph = [byte[]]::new($phSize)
        $loads = 0
        $minimum = [long]::MaxValue
        for ($i=0; $i -lt $count; $i++) {
            $stream.ReadExactly($ph,0,$phSize)
            if ([BitConverter]::ToUInt32($ph,0) -ne 1) { continue } # PT_LOAD
            if ($wide) {
                $offset = [BitConverter]::ToUInt64($ph,8)
                $vaddr  = [BitConverter]::ToUInt64($ph,16)
                $bytes  = [BitConverter]::ToUInt64($ph,32)
                $memory = [BitConverter]::ToUInt64($ph,40)
                $align  = [BitConverter]::ToUInt64($ph,48)
            } else {
                $offset = [BitConverter]::ToUInt32($ph,4)
                $vaddr  = [BitConverter]::ToUInt32($ph,8)
                $bytes  = [BitConverter]::ToUInt32($ph,16)
                $memory = [BitConverter]::ToUInt32($ph,20)
                $align  = [BitConverter]::ToUInt32($ph,28)
            }
            if ($offset -gt $Entry.Length -or $bytes -gt $Entry.Length - $offset -or
                $bytes -gt $memory -or $align -lt $page -or ($align -band ($align - 1)) -ne 0 -or
                ($offset % $align) -ne ($vaddr % $align)) {
                throw "Ungültiges PT_LOAD-Segment $i in $name (Mindestausrichtung $page Bytes)"
            }
            $loads++
            if ($align -lt $minimum) { $minimum = $align }
        }
        if (!$loads) { throw "Kein PT_LOAD in $name" }
        Write-Verbose "$name – $loads PT_LOAD, mindestens $minimum Bytes"
        [pscustomobject]@{ Abi=$Abi; Segments=$loads; Alignment=$minimum }
    } finally { $stream.Dispose() }
}

$expectedHash = $null
if (!$Apk) {
    $lines = @(Get-Content -LiteralPath "$root/artifacts/SHA256SUMS" |
        Where-Object { $_ -cmatch '^([a-fA-F0-9]{64})  (DroidDNS-[\w.-]+-universal-release\.apk)$' })
    if ($lines.Count -ne 1) { throw 'Genau eine Universal-APK in artifacts/SHA256SUMS erwartet.' }
    $expectedHash, $leaf = $lines[0] -split '  ',2
    $Apk = Join-Path "$root/artifacts" $leaf
}
$file = Get-Item -LiteralPath $Apk
$path = $file.FullName
$lock = [IO.File]::Open($path, 'Open', 'Read', 'Read')
try {
    if ($lock.Length -ge $sizeLimit) {
        throw "Die Universal-APK muss kleiner als $($sizeLimit) Bytes sein."
    }
    $digest = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($expectedHash -and $digest -ne $expectedHash) { throw 'APK weicht von SHA256SUMS ab.' }
    $certs = @(& "$Jdk/bin/java.exe" --enable-native-access=ALL-UNNAMED -jar "$tools/lib/apksigner.jar" verify --min-sdk-version 26 --max-sdk-version 37 --verbose --print-certs $path)
    $pins = @($certs -cmatch '^Signer #\d+ certificate SHA-256 digest:')
    if ($pins.Count -ne 1 -or $pins[0] -cne "Signer #1 certificate SHA-256 digest: $expectedSigner" -or
        !($certs -cmatch '^Verified using v2 scheme .*: true$') -or !($certs -cmatch '^Verified using v3 scheme .*: true$')) {
        throw 'Expected one valid APK signer with v2 and v3 signatures.'
    }
    & "$tools/zipalign.exe" -c -P 16 4 $path | Out-Null
    $badging = @(& "$tools/aapt2.exe" dump badging $path)
    $manifest = @(& "$tools/aapt2.exe" dump xmltree $path --file AndroidManifest.xml)
    $identity = @($badging -cmatch '^package:')
    if ($identity.Count -ne 1 -or $identity[0] -cnotmatch "^package: name='io\.droiddns\.app' versionCode='([1-9]\d*)' versionName='([^']+)' ") {
        throw 'Keine eigenständige DroidDNS-App.'
    }
    $code, $version = $Matches[1], $Matches[2]
    if ([int]$code -lt 1 -or $version -cnotmatch '^\d+\.\d+\.\d+(-[a-z0-9.]+)?$' -or
        ($expectedHash -and $file.Name -cne "DroidDNS-$version-universal-release.apk")) {
        throw 'Unerwartete DroidDNS-Version oder abweichender Dateiname im Prüfsummenverzeichnis.'
    }
    if ($badging -cnotcontains "minSdkVersion:'26'" -or $badging -cnotcontains "targetSdkVersion:'37'" -or
        $badging -cmatch '^(application-debuggable|maxSdkVersion:)' -or
        $manifest -match ':(debuggable|testOnly|isSplitRequired)\([^)]*\)=(?!false)|\bA: split=|E: (uses-split|instrumentation)\b' -or
        !($manifest -cmatch ':extractNativeLibs\([^)]*\)=true$') -or
        !($badging -cmatch "^launchable-activity: name='io\.droiddns\.app\.MainActivity'") -or
        !($manifest -cmatch '="io\.droiddns\.app\.ServerService"') -or
        $manifest -match 'io\.droiddns\.(socketlab|broker|probe|bindtest)|BindService|LabActivity|BIND_DNS_TEST') {
        throw 'Release-Manifest, SDK, Startkomponenten oder Labortrennung fehlerhaft.'
    }
    # System boot is the only activation broadcast. Direct Boot must not access the private account.
    $boot = @($manifest | Select-String -Pattern '="io\.droiddns\.app\.BootReceiver"' -Context 3,8)
    if ($boot.Count -ne 1 -or
        !($manifest -cmatch '="android\.permission\.RECEIVE_BOOT_COMPLETED"') -or
        !($manifest -cmatch '="android\.permission\.ACCESS_BACKGROUND_LOCATION"') -or
        ($manifest -match 'LOCKED_BOOT_COMPLETED|:directBootAware\([^)]*\)=true')) {
        throw 'Unexpected boot capabilities.'
    }
    $receiver = @($boot[0].Context.PreContext) + @($boot[0].Context.PostContext)
    if (!($receiver -cmatch 'E: receiver\b') -or !($receiver -cmatch ':exported\([^)]*\)=false') -or
        !($receiver -cmatch '="android\.intent\.action\.BOOT_COMPLETED"')) {
        throw 'Missing private boot receiver.'
    }
    # aapt2 ergänzt faketouch für jede App. Optionale Hardware bleibt zulässig.
    $required = @($badging -cmatch "^\s*uses-(implied-)?feature: name='android\.hardware\.")
    if ($required -cnotmatch "name='android\.hardware\.faketouch'" -or
        $manifest -cmatch '="android\.hardware\.faketouch"') {
        throw "Unerwartete Hardwarepflicht im Manifest oder über Berechtigungen. $required"
    }
    if ($badging -cnotcontains "native-code: '$($abis -join "' '")'") {
        throw "Keine Universal-APK. Erwartete ABIs sind $($abis -join ', ')."
    }

    & "$root/engine/Verify-Apk.ps1" -Apk $path -Abi universal | Write-Verbose
    $inventory = '3/3 SHA-256 lokal und im APK gegen aktuellen Katalog geprüft'
    $zip = [IO.Compression.ZipFile]::OpenRead($path)
    try {
        $seen = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
        $headers = @(foreach ($entry in $zip.Entries) {
            $name = $entry.FullName
            if (!$seen.Add($name) -or $name -match '\\|(^|/)\.\.?/|^/|\.apk$') {
                throw "Unerwarteter oder doppelter APK-Eintrag $name"
            }
            if ($name -notmatch '^lib/|\.so$') { continue }
            if ($name -cnotmatch '^lib/([^/]+)/(libadguardhome|libdgbind|libandroidx\.graphics\.path)\.so$' -or
                $Matches[1] -cnotin $abis) { throw "Unerwartete native Datei $name" }
            Read-ElfLoads -Entry $entry -Abi $Matches[1]
        })
        if ($headers.Count -ne 9) { throw 'Pro ABI werden Engine, Porthelfer und AndroidX-Bibliothek erwartet.' }
    } finally { $zip.Dispose() }
    [pscustomobject]@{
        Result = 'PASS'
        Apk = $file.Name
        Bytes = $lock.Length
        SHA256 = $digest
        Package = "io.droiddns.app $version ($code)"
        Android = 'minSdk 26, targetSdk 37, eigenständiger Release'
        Signature = 'APK Signature Scheme v2 + v3'
        SignerSHA256 = $expectedSigner
        Hardware = 'Nur implizites faketouch zugelassen'
        ABIs = $abis -join ', '
        Engines = $inventory
        Helpers = $inventory
        Zip = 'zipalign -c -P 16 4, extractNativeLibs=true'
        ELF = "$($headers.Count) Dateien, $(($headers | Measure-Object Segments -Sum).Sum) PT_LOAD, kleinste Ausrichtung $(($headers | Measure-Object Alignment -Minimum).Minimum) Bytes"
    }
} finally { $lock.Dispose() }
