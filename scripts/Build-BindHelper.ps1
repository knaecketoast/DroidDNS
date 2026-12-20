#requires -Version 7.3
[CmdletBinding()]
param([string] $Sdk = ($env:ANDROID_HOME ?? $env:ANDROID_SDK_ROOT ?? "$env:LOCALAPPDATA\Android\Sdk"))
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = Split-Path -Parent $PSScriptRoot
$ndk = Join-Path $Sdk 'ndk/30.0.16248370/toolchains/llvm/prebuilt/windows-x86_64/bin'
$targets = [ordered]@{
    'arm64-v8a'   = 'aarch64'
    'armeabi-v7a' = 'armv7a'
    'x86_64'      = 'x86_64'
}
Push-Location $root
try {
    foreach ($abi in $targets.Keys) {
        $cpu = $targets[$abi]
        $compiler = "$ndk/$cpu-linux-android26-clang.cmd"
        if ($cpu -eq 'armv7a') { $compiler = "$ndk/armv7a-linux-androideabi26-clang.cmd" }
        $out = "engine/libs/$abi"
        $null = New-Item -ItemType Directory -Force $out
        $exe = "$out/libdgbind.so"
        & $compiler -std=c17 -O2 -Wall -Wextra -Werror -fPIE -pie -fstack-protector-strong -D_FORTIFY_SOURCE=2 -s '-Wl,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384' -o $exe root-helper/bind53.c
        $elf = & "$ndk/llvm-readelf.exe" --program-headers --dynamic $exe
        if (!($elf -match '\(FLAGS_1\).*PIE') -or !($elf -match 'GNU_RELRO') -or
            !($elf -match 'GNU_STACK.* RW ') -or !($elf -match 'BIND_NOW') -or
            !($elf -match '/system/bin/linker(64)?\]')) { throw "Unexpected helper ELF on $abi" }
        (Get-FileHash $exe).Hash.ToLowerInvariant() + "  $abi/libdgbind.so"
    }
} finally { Pop-Location }
