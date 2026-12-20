#requires -Version 7.3
[CmdletBinding()]
param(
    [Parameter(Mandatory, Position=0)]
    [string] $Apk,
    [ValidateSet('universal','arm64-v8a','armeabi-v7a','x86_64')]
    [string] $Abi = 'universal'
)

$ErrorActionPreference = 'Stop'
# Für Debug- und Release-APKs ausschließlich den aktuellen DroidDNS-Katalog verwenden.
$catalog = Get-Content -LiteralPath "$PSScriptRoot/DEPENDENCIES.json" -Raw | ConvertFrom-Json
if ($catalog.binaries.Count -ne 3) { throw 'Unerwarteter Engine-Katalog.' }
$expected = [Collections.Generic.Dictionary[string,string]]::new([StringComparer]::Ordinal)
foreach ($binary in $catalog.binaries) {
    if ($binary.abi -cnotin 'arm64-v8a','armeabi-v7a','x86_64' -or
        $binary.sha256 -cnotmatch '\A[0-9a-f]{64}\z' -or $binary.bindSha256 -cnotmatch '\A[0-9a-f]{64}\z') {
        throw 'Ungültige ABI oder Prüfsumme im Engine-Katalog.'
    }
    if ($Abi -eq 'universal' -or $binary.abi -eq $Abi) {
        $expected.Add("lib/$($binary.abi)/libadguardhome.so", $binary.sha256)
        $expected.Add("lib/$($binary.abi)/libdgbind.so", $binary.bindSha256)
        $dir = "$PSScriptRoot/libs/$($binary.abi)"
        if ((Get-FileHash -LiteralPath "$dir/libadguardhome.so" -Algorithm SHA256).Hash -ne $binary.sha256 -or
            (Get-FileHash -LiteralPath "$dir/libdgbind.so" -Algorithm SHA256).Hash -ne $binary.bindSha256) {
            throw "Lokale Engine oder Porthelfer für $($binary.abi) weicht vom Katalog ab."
        }
    }
}
if ($expected.Count -ne $(if ($Abi -eq 'universal') { 6 } else { 2 })) { throw 'Unexpected inventory' }
$file = Get-Item -LiteralPath $Apk
$zip = [IO.Compression.ZipFile]::OpenRead($file.FullName)
try {
    foreach ($entry in $zip.Entries) {
        if ($entry.Name -notin 'libadguardhome.so','libdgbind.so') { continue }
        $name = $entry.FullName
        if ($name -cnotin $expected.Keys) { throw "Duplicate or unexpected engine $name in $Apk" }
        $stream = $entry.Open()
        try { $actual = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($stream)) }
        finally { $stream.Dispose() }
        if ($actual -ne $expected[$name]) { throw "Engine checksum mismatch for $name in $Apk" }
        [void]$expected.Remove($name)
    }
    if ($expected.Count) { throw "Missing engines in $Apk ($($expected.Keys -join ', '))" }
    Write-Output "Verified $Abi AdGuard Home and DNS helper in $($file.Name)"
} finally {
    $zip.Dispose()
}
