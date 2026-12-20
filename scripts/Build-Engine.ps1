#requires -Version 7.3
[CmdletBinding()]
param(
    [ValidateSet('arm64-v8a','armeabi-v7a','x86_64')]
    [string[]] $Abi = @('arm64-v8a','armeabi-v7a','x86_64'),
    [string] $Sdk = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }),
    [switch] $Test,
    [switch] $Audit,
    # Optional unprivileged Linux socket tests under WSL Ubuntu, also offline.
    [switch] $TestPort53,
    # Offline Android rebuild using an already prepared, verified checkout and UI.
    [switch] $UsePrepared
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = Split-Path -Parent $PSScriptRoot
$tools = Join-Path $root '.tools'
$source = Join-Path $root 'vendor/AdGuardHome'
$version = 'v1.0.2'
$commit = 'f22b1d1a1418189d6d2b07742f25df6fc3c4b32b'
$repo = 'https://github.com/AdguardTeam/AdGuardHome.git'
$ndk = Join-Path $Sdk 'ndk/30.0.16248370/toolchains/llvm/prebuilt/windows-x86_64/bin'
$targets = @{
    'arm64-v8a'   = @('arm64', 'aarch64-linux-android26-clang.cmd')
    'armeabi-v7a' = @('arm', 'armv7a-linux-androideabi26-clang.cmd')
    'x86_64'      = @('amd64', 'x86_64-linux-android26-clang.cmd')
}

function Assert-Digest([string] $File, [string] $Expected) {
    if ((Get-FileHash -LiteralPath $File -Algorithm SHA256).Hash -ne $Expected) {
        throw "SHA-256 mismatch: $File"
    }
}

function Initialize-GoToolchain {
    $archive = 'go1.27.5.windows-amd64.zip'
    $zip = Join-Path $tools $archive
    if (!(Test-Path -LiteralPath $zip)) {
        if ($UsePrepared) { throw 'Prepared Go archive missing' }
        curl.exe --fail --silent --show-error --location --retry 3 --proto '=https' "https://go.dev/dl/$archive" -o $zip
    }
    Assert-Digest $zip 'd32fac0b088b92c35df5c230fd5e8a71f3b68c5196c5c53dd349cbcb989e1847'
    if (!(Test-Path "$tools/go")) { tar.exe -xf $zip -C $tools }
    Assert-Digest "$tools/go/bin/go.exe" 'cd2b16395b939317e74e2237612ebd7a95cca6d423427f71905fb26341cdb109'
    $env:PATH = "$tools\go\bin;$env:PATH"
    $env:GOROOT = "$tools\go"
    $env:GOPATH = "$tools\gopath"
    $env:GOCACHE = "$tools\gocache"
    $env:GOTOOLCHAIN = 'local'
    $env:GOWORK = 'off'
    $env:GOENV = 'off'
    $env:GOPROXY = 'https://proxy.golang.org'
    $env:GOSUMDB = 'sum.golang.org'
    $env:GOFLAGS = ''
    $env:GOOS = 'windows'
    $env:GOARCH = 'amd64'
    $env:CGO_ENABLED = '0'
    go.exe version
}

function Initialize-EngineSource {
    if (!(Test-Path -LiteralPath $source)) {
        if ($UsePrepared) { throw 'Prepared source missing' }
        git -c core.autocrlf=false clone --depth 1 --branch $version $repo $source
    }
    Set-Location -LiteralPath $source
    if ((git remote get-url origin) -ne $repo -or (git rev-parse HEAD) -ne $commit) {
        throw 'Unexpected source repository or commit in vendor/AdGuardHome'
    }
    $previous = '76af4ee30a548ee025ed3cc84cc14f0d4c86a438'
    $tree = '087c3143e7db2933f5948a4f2f23b380aeac5d98'
    $lan = "$root/patches/adguardhome-$version-lan.patch"
    $newFile = 'internal/home/droiddns_lan.go'
    if ($UsePrepared) {
        $env:GIT_OPTIONAL_LOCKS='0'
        $env:GIT_ALTERNATE_OBJECT_DIRECTORIES=(Resolve-Path .git/objects).Path
        $env:GIT_OBJECT_DIRECTORY=(New-Item -ItemType Directory -Force "$tools/engine-port53/objects").FullName
    }
    $env:GIT_INDEX_FILE = "$tools/engine-index"
    git read-tree $commit
    git apply --cached "$root/patches/adguardhome-$version.patch" "$root/patches/adguardhome-$version-dependencies.patch"
    if ((git write-tree) -ne $previous) { throw 'Unexpected base integration' }
    git apply --cached $lan
    if ((git write-tree) -ne $tree) { throw 'Patch set does not match the reviewed tree' }
    $env:GIT_INDEX_FILE = $null
    $changes = git status --porcelain --untracked-files=normal
    if (!$changes -and !$UsePrepared) {
        git apply --check "$root/patches/adguardhome-$version.patch" "$root/patches/adguardhome-$version-dependencies.patch"
        git apply "$root/patches/adguardhome-$version.patch" "$root/patches/adguardhome-$version-dependencies.patch"
    }
    # Check the patched tree, including modifications on repeated builds.
    # Use a private index so the developer's Git index is untouched.
    $env:GIT_INDEX_FILE = "$tools/engine-index"
    git read-tree $commit
    git -c core.autocrlf=false add --update
    if (!$UsePrepared -and (git write-tree) -eq $previous -and !(git ls-files --others --exclude-standard) -and !(Test-Path $newFile)) {
        git apply --check $lan
        git apply $lan
        git -c core.autocrlf=false add --update
    }
    if (Test-Path -LiteralPath $newFile) { git -c core.autocrlf=false add -- $newFile }
    if ((git write-tree) -ne $tree -or
        (git ls-files --others --exclude-standard)) {
        throw 'Unexpected AdGuard Home sources. Preserve local changes outside vendor and use a clean checkout.'
    }
    $env:GIT_INDEX_FILE = $null
    if (Get-ChildItem -LiteralPath build -Force | Where-Object Name -NotIn 'static','gitkeep') {
        throw 'Unexpected file in upstream build/ would be embedded by Go'
    }
}

function Initialize-ServiceOverlay {
    # Replace the generated SVG literals before compilation. A runtime change
    # would leave the original marks in read-only sections of the executable.
    $work = Join-Path $tools 'engine-port53'
    $null = New-Item -ItemType Directory -Force $work
    $list = (Resolve-Path -LiteralPath 'internal/filtering/servicelist.go').Path
    $original = [IO.File]::ReadAllText($list)
    $entries = [regex]'(?m)^(\tID: +"([a-z0-9]{2})[a-z0-9_]*",\r?\n\tName: +"[^"\r\n]+",\r?\n\tIconSVG: \[\]byte\()"<svg[^\r\n]+</svg>"\),\r?$'
    if ($entries.Matches($original).Count -ne 142 -or [regex]::Matches($original, 'IconSVG:').Count -ne 142) {
        throw 'Review the blocked service registry and its graphics'
    }
    # Only two allowlisted ASCII characters can enter the neutral text badge.
    # Full names, IDs, groups and all DNS filtering rules remain unchanged.
    $plain = $entries.Replace($original, {
        param($entry)
        $entry.Groups[1].Value + '`<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" aria-hidden="true">' +
            '<rect x="1" y="1" width="22" height="22" rx="5" fill="currentColor" opacity=".12"/>' +
            '<text x="12" y="16" text-anchor="middle" font-family="sans-serif" font-size="11" fill="currentColor">' +
            $entry.Groups[2].Value.ToUpperInvariant() + '</text></svg>`),'
    })
    $out = Join-Path $work 'servicelist.go'
    [IO.File]::WriteAllText($out, "// Modified by DroidDNS on 2026-12-20 to use text badges.`n"+$plain)
    return @{$list=$out}
}

function Initialize-Port53Overlay([hashtable] $replace) {
    # Go cannot overlay GOMODCACHE. Use a byte-verified, unmodified module
    # copy and a stable relative replacement to keep host paths out of the ELF.
    $zip="$env:GOPATH/pkg/mod/cache/download/github.com/!adguard!team/dnsproxy/@v/v0.87.0.zip"
    Assert-Digest $zip '9f3a80e40a5fc34ab50f855741258c93deca3120595580f8f93f334ef0d31f1e'
    $work=Join-Path $tools 'engine-port53'
    $relative='github.com/AdguardTeam/dnsproxy@v0.87.0'
    $proxy=Join-Path $work $relative
    if (!(Test-Path -LiteralPath $proxy)) { [IO.Compression.ZipFile]::ExtractToDirectory($zip,$work) }
    $archive=[IO.Compression.ZipFile]::OpenRead($zip)
    try {
        $files=@(Get-ChildItem -LiteralPath $proxy -Force -File -Recurse)
        if ($files.Count -ne $archive.Entries.Count) { throw 'Unexpected dnsproxy file count' }
        foreach ($entry in $archive.Entries) {
            $stream=$entry.Open()
            try { $expected=[Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($stream)) }
            finally { $stream.Dispose() }
            Assert-Digest (Join-Path $work $entry.FullName) $expected
        }
    } finally { $archive.Dispose() }
    Copy-Item go.mod,go.sum -Destination $work -Force
    go.exe mod edit "-modfile=$work/go.mod" "-replace=github.com/AdguardTeam/dnsproxy=../../.tools/engine-port53/$relative"
    function Add-OverlayFile($Path, $Name, $Edits) {
        $file=(Resolve-Path -LiteralPath $Path).Path
        $text=[IO.File]::ReadAllText($file)
        foreach ($anchor in $Edits.Keys) {
            if ($text.Split($anchor,[StringSplitOptions]::None).Count -ne 2) { throw "Unexpected source in $Name" }
            $text=$text.Replace($anchor,$Edits[$anchor])
        }
        # Preserve the upstream files and identify the modified Apache-2.0 copies.
        if ($Name -in 'server.go','serverudp.go','servertcp.go') {
            $text="// Modified by DroidDNS on 2026-12-20 for Android port 53 binding and session control.`n"+$text
        }
        [IO.File]::WriteAllText("$work/$Name",$text)
        $replace[$file]=(Resolve-Path -LiteralPath "$work/$Name").Path
    }
    # Keep Android's language independent of AGH's saved profile. Read the
    # private choice after releasing the config lock, with no public API.
    foreach ($file in 'language.go','open_linux.go') {
        $replace[[IO.Path]::GetFullPath("$source/internal/home/dg_$file")]=(Resolve-Path "$root/engine/language/$file").Path
    }
    $writeStatus='aghhttp.WriteJSONResponseOK(ctx, l, w, r, resp)'
    $writeProfile='aghhttp.WriteJSONResponseOK(ctx, web.logger, w, r, resp)'
    $override="resp.Language = dgLanguage(resp.Language)`n`t"
    Add-OverlayFile 'internal/home/control.go' 'control.go' @{
        $writeStatus=$override+$writeStatus
    }
    $compare='if config.Language == lang && config.Theme == theme {'
    Add-OverlayFile 'internal/home/profilehttp.go' 'profilehttp.go' @{
        $writeProfile=$override+$writeProfile
        $compare='if dgLanguageEnv() != "" { lang = config.Language }'+"`n`t`t"+$compare
    }
    $public='if isPublicResource(path) {'
    Add-OverlayFile 'internal/home/authhttp.go' 'authhttp.go' @{
        $public='if dgRedirectLanguage(w, r) { return true }'+"`n`t"+$public
    }
    # Run only isolated tests through AGH's actual local and LAN middleware.
    $testOverlay=$replace.Clone()
    foreach ($file in 'open_windows.go','language_test.go') {
        $testOverlay[[IO.Path]::GetFullPath("$source/internal/home/dg_$file")]=(Resolve-Path "$root/engine/language/$file").Path
    }
    @{Replace=$testOverlay} | ConvertTo-Json | Set-Content "$work/language-tests.json" -Encoding utf8NoBOM
    go.exe test -count=1 -mod=readonly -buildvcs=false "-overlay=$work/language-tests.json" -run '^TestDroidDNSLanguage' ./internal/home
    foreach ($file in 'target.go','bind_android.go','proxy_android.go','session.go') {
        $replace[[IO.Path]::GetFullPath("$proxy/proxy/dg_$file")]=(Resolve-Path "$root/engine/port53/$file").Path
    }
    $hook='func (p *Proxy) startListeners(ctx context.Context) (err error) {'
    Add-OverlayFile "$proxy/proxy/server.go" 'server.go' @{
        $hook=$hook+"`n if DroidDNSPort53() { return p.dgStart(ctx) }"
        'if d.Conn != nil {'='if d.Conn != nil && (dgLive == nil || d.Proto != ProtoUDP) {'
        'p.respondUDP(d.Res,'='p.respondUDP(ctx, d.Res,'
    }
    # Keep the generation from reception, even across a semaphore wait.
    # Gate the final UDP syscall, including malformed requests (FORMERR).
    $write='n, err := proxynetutil.UDPWrite(bytes, conn, raddr, laddr)'
    Add-OverlayFile "$proxy/proxy/serverudp.go" 'serverudp.go' @{
        'n, localIP, remoteAddr, err := proxynetutil.UDPRead(conn, b, p.udpOOBSize)'='n, localIP, remoteAddr, requestCtx, err := dgReadUDP(ctx, conn, b, p.udpOOBSize)'
        'p.udpHandlePacket(ctx, packet,'='if dgLive != nil && requestCtx.Err() != nil { return }'+"`n"+'p.udpHandlePacket(requestCtx, packet,'
        'p.respondUDP(resp, conn,'='p.respondUDP(ctx, resp, conn,'
        'func (p *Proxy) respondUDP('='func (p *Proxy) respondUDP(ctx context.Context,'
        $write='if dgLive != nil { if !dgLive.beginUDPWrite(ctx, conn) { return nil }; defer dgLive.io.Done() }'+"`n"+$write
    }
    $requestCtx='ctx, cancel := p.reqCtx.New(ctx)'
    Add-OverlayFile "$proxy/proxy/servertcp.go" 'servertcp.go' @{
        $requestCtx='if c, ok := conn.(*dgConn); ok { ctx = dgRequestContext{c.epoch.ctx, ctx} }'+"`n"+$requestCtx
        'if req == nil {'='if req == nil || (dgLive != nil && ctx.Err() != nil) {'
    }
    $validate='if listen := os.Getenv("DROIDDNS_LISTEN"); listen != "" {'
    $bind='config.DNS.BindHosts = append(config.DNS.BindHosts, addr.Addr())'
    Add-OverlayFile 'internal/home/config.go' 'config.go' @{
        $validate='if err = proxy.DroidDNSValidateBind(config.DNS.ServePlainDNS, config.TLS.Enabled || (config.HTTPConfig.DoH != nil && config.HTTPConfig.DoH.InsecureEnabled)); err != nil { return err }'+"`n"+$validate
        $bind='if proxy.DroidDNSPort53() { config.DNS.BindHosts = []netip.Addr{addr.Addr()} } else { '+$bind+' }'
    }
    $imports='import ('
    $withProxy=$imports+"`n"+'"github.com/AdguardTeam/dnsproxy/proxy"'
    Add-OverlayFile 'internal/home/home.go' 'home.go' @{
        $imports=$withProxy
        '_, _ = os.Stdin.Read(make([]byte, 1))'='proxy.DroidDNSMonitor()'
    }
    Add-OverlayFile 'internal/home/droiddns_lan.go' 'droiddns_lan.go' @{
        $imports=$withProxy
        'net.Listen("tcp", server.Addr)'='proxy.DroidDNSListenLAN(server.Addr)'
    }
    $cancel='func (h *signalHandler) shutdown(ctx context.Context) {'
    Add-OverlayFile 'internal/home/signal.go' 'signal.go' @{
        $imports=$withProxy
        $cancel=$cancel+"`n proxy.DroidDNSCancelBind()"
    }
    # Reject runtime ACL and listener changes before touching the live sockets.
    $deny="`n if proxy.DroidDNSPort53() { w.WriteHeader(http.StatusForbidden); return }"
    $access='func (s *Server) handleAccessSet(w http.ResponseWriter, r *http.Request) {'
    Add-OverlayFile 'internal/dnsforward/access.go' 'access.go' @{
        $imports=$withProxy
        $access=$access+$deny
    }
    $tls='func (web *webAPI) handleTLSConfigure(w http.ResponseWriter, r *http.Request) {'
    Add-OverlayFile 'internal/home/web.go' 'web.go' @{
        $imports=$withProxy
        $tls=$tls+$deny
    }
    $restart='func (s *Server) Reconfigure(ctx context.Context, conf *ServerConfig) error {'
    Add-OverlayFile 'internal/dnsforward/dnsforward.go' 'dnsforward.go' @{
        $restart=$restart+"`n"+'if proxy.DroidDNSPort53() { return fmt.Errorf("DNS listener fixed for this session") }'
    }
    @{Replace=$replace} | ConvertTo-Json | Set-Content "$work/overlay.json" -Encoding utf8NoBOM
    if ($TestPort53) {
        # Cross-compile the very same proxy overlay. Only our isolated tests
        # are included. Upstream tests may contact real network services.
        foreach ($name in 'bind','proxy') {
            $replace["$proxy\proxy\dg_${name}_linux.go"]=$replace["$proxy\proxy\dg_${name}_android.go"]
        }
        foreach ($name in 'bind_linux','target','session_linux') {
            $replace["$proxy\proxy\dg_${name}_test.go"]=(Resolve-Path "$root/engine/port53/${name}_test.go").Path
        }
        foreach ($file in Get-ChildItem -LiteralPath "$proxy/proxy" -Filter '*_test.go') {
            $replace[$file.FullName]=''
        }
        @{Replace=$replace} | ConvertTo-Json | Set-Content "$work/overlay-linux.json" -Encoding utf8NoBOM
        $env:GOOS='linux'
        $env:GOARCH='amd64'
        go.exe test -trimpath -c -mod=readonly -buildvcs=false "-modfile=$work/go.mod" "-overlay=$work/overlay-linux.json" -o "$work/port53.test" github.com/AdguardTeam/dnsproxy/proxy
        $binary=wsl.exe --distribution Ubuntu --user nobody --exec wslpath -a -u "$work\port53.test"
        wsl.exe --distribution Ubuntu --user nobody --exec $binary '-test.v' '-test.timeout=20s'
    }
}

function Build-AndroidExecutable([string] $Target) {
    $env:GOOS = 'android'
    $env:GOARCH = $targets[$Target][0]
    $env:GOARM = '7'
    $env:CGO_ENABLED = '1'
    $env:CC = Join-Path $ndk $targets[$Target][1]
    $out = Join-Path $root "engine/libs/$Target"
    New-Item -ItemType Directory -Force $out | Out-Null
    $exe = Join-Path $out 'libadguardhome.so'
    $flags = "$ldflags -extldflags=-Wl,-z,max-page-size=16384"
    go.exe build -trimpath -buildvcs=false -mod=readonly "-modfile=$tools/engine-port53/go.mod" "-overlay=$tools/engine-port53/overlay.json" -buildmode=pie -ldflags="$flags" -o $exe .
    $elf = & "$ndk/llvm-readelf.exe" --program-headers --dynamic $exe
    $loads = @($elf -match '^\s*LOAD\s')
    if (!$loads.Count -or ($loads -notmatch '0x4000\s*$') -or
        !($elf -match '\(FLAGS_1\).*PIE') -or !($elf -match '/system/bin/linker(64)?\]')) {
        throw "Unexpected ELF type, interpreter or segment alignment for $Target"
    }
    $hash = (Get-FileHash -LiteralPath $exe).Hash.ToLowerInvariant()
    Write-Output "$hash  $Target/libadguardhome.so"
    node.exe "$root/engine/Test-Graphics.mjs" $exe
    go.exe version -m $exe | Select-Object -Skip 1 | Set-Content "$out/../$Target.modules.txt" -Encoding utf8NoBOM
    if ($Audit) { & "$env:GOPATH/bin/govulncheck.exe" -mode=binary $exe }
}

$saved = @{}
foreach ($key in 'PATH','GOROOT','GOPATH','GOCACHE','GOTOOLCHAIN','GOWORK','GOENV','GOPROXY','GOSUMDB',
              'GOFLAGS','GOOS','GOARCH','GOARM','CGO_ENABLED','CC','GIT_INDEX_FILE','npm_config_cache',
              'GIT_OPTIONAL_LOCKS','GIT_OBJECT_DIRECTORY','GIT_ALTERNATE_OBJECT_DIRECTORIES','GOMODCACHE') {
    $saved[$key] = [Environment]::GetEnvironmentVariable($key)
}
Push-Location -LiteralPath $root
try {
    if (!(Test-Path "$ndk/llvm-readelf.exe")) { throw "Missing pinned NDK in $Sdk" }
    if ($UsePrepared -and ($Test -or $Audit)) { throw 'UsePrepared only supports offline Android builds' }
    if (!$UsePrepared -and ((node.exe --version) -ne 'v24.21.0' -or (npm.cmd --version) -ne '11.19.0')) {
        throw 'Use Node.js 24.21.0 with npm 11.19.0 for the locked UI build'
    }
    New-Item -ItemType Directory -Force $tools,"$root/vendor","$root/engine/libs" | Out-Null
    $env:GIT_INDEX_FILE = $null
    Initialize-GoToolchain
    $env:GOMODCACHE="$env:GOPATH/pkg/mod"
    if ($UsePrepared) { $env:GOPROXY='off' }
    Initialize-EngineSource
    if (!$UsePrepared) { go.exe mod download }
    go.exe mod verify
    if (!$UsePrepared) {
        $env:npm_config_cache = "$tools/engine-npm"
        npm.cmd --prefix client_v2 ci --ignore-scripts --no-progress --no-fund --no-audit
        node.exe "$root/engine/language/build-web.mjs"
    }
    node.exe "$root/engine/language/build-web.mjs" --check
    if (!(Test-Path build/static/index.html) -or !(Test-Path build/static/login.html)) {
        throw 'Missing original web assets'
    }
    if ($Audit) {
        npm.cmd --prefix client_v2 audit --omit=dev
        go.exe install golang.org/x/vuln/cmd/govulncheck@v1.11.0
    }
    $pkg = 'github.com/AdguardTeam/AdGuardHome/internal/version'
    $ldflags = "-s -w -X $pkg.version=$version -X $pkg.channel=release -X $pkg.committime=1796656721"
    $serviceOverlay = Initialize-ServiceOverlay
    if ($Test) {
        @{Replace=$serviceOverlay} | ConvertTo-Json | Set-Content "$tools/engine-port53/services.json" -Encoding utf8NoBOM
        go.exe build -trimpath -buildvcs=false -mod=readonly "-overlay=$tools/engine-port53/services.json" -ldflags="$ldflags" -o "$tools/engine-windows.exe" .
        node.exe "$root/engine/Test-Graphics.mjs" "$tools/engine-windows.exe"
        node.exe "$root/engine/Test-Host.mjs"
        node.exe "$root/engine/Test-Lan.mjs"
        npm.cmd --prefix client_v2 run test -- --maxWorkers=4
    }
    go.exe test -mod=readonly "$root/engine/port53/target.go" "$root/engine/port53/target_test.go"
    Initialize-Port53Overlay $serviceOverlay
    foreach ($target in $Abi) { Build-AndroidExecutable $target }
} finally {
    Pop-Location
    # An empty GIT_OBJECT_DIRECTORY breaks subsequent Git and inventory calls.
    foreach ($key in $saved.Keys) { [Environment]::SetEnvironmentVariable($key, $saved[$key] ?? [NullString]::Value) }
}
