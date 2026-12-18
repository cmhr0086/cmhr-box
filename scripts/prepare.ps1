param([switch]$CheckOnly)
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot)
try {
    $upstream = 'upstream/v2rayNG'
    $hev = (git -C $upstream rev-parse HEAD:hev-socks5-tunnel)
    $xray = (git -C $upstream rev-parse HEAD:AndroidLibXrayLite)
    if (!$hev -or !$xray) { throw 'Initialize the upstream submodules first.' }
    if ((Get-Content native/libs/.hev-commit) -ne "$hev-30.0.16248370") { throw 'Rebuild HEV for this upstream revision.' }
    if ($xray -eq '2588aa7d8eb8879a05ba98f263d13faf4facdaf1') {
        $aar = 'native/libs/libv2ray.aar'
        $expected = '228E169A49C44A7F49474C8EFF900201C035F2E1ABE16088DFEEAEE491544D20'
        $stamp = 'native/libs/.libv2ray-tag'
        if (!(Test-Path $aar) -or ((Test-Path $stamp) -and (Get-Content $stamp -Raw).Trim() -ne 'v26.12.11')) {
            $tmp = "$aar.$([guid]::NewGuid().ToString('N')).tmp"
            curl.exe -fL --retry 3 -o $tmp https://github.com/2dust/AndroidLibXrayLite/releases/download/v26.12.11/libv2ray.aar
            if ($LASTEXITCODE -or (Get-FileHash $tmp).Hash -ne $expected) { throw 'Xray download or checksum failed.' }
            Move-Item -LiteralPath $tmp -Destination $aar -Force
            'v26.12.11' | Set-Content $stamp -Encoding ascii
        }
        if ((Get-FileHash $aar).Hash -ne $expected) { throw 'Unexpected Xray AAR for v26.12.11.' }
    } else {
        $tag = Get-Content native/libs/.libv2ray-tag
        $refs = git ls-remote --tags https://github.com/2dust/AndroidLibXrayLite "refs/tags/$tag" "refs/tags/$tag^{}"
        if ($LASTEXITCODE -or !($refs -match "^$xray\s")) { throw 'Xray tag mismatch.' }
    }
    $stage = '.patched/stage-' + [guid]::NewGuid().ToString('N')
    $dir = New-Item -ItemType Directory -Path $stage -Force
    git -c core.autocrlf=false -C $upstream archive --format=zip "--output=$($dir.FullName)\src.zip" HEAD V2rayNG/app
    if ($LASTEXITCODE) { throw 'Failed to export upstream sources.' }
    # Git Bash's GNU tar may precede Windows bsdtar on PATH and cannot read ZIP.
    & "$env:SystemRoot\System32\tar.exe" -xf "$stage/src.zip" -C $stage
    if ($LASTEXITCODE) { throw 'Archive extraction failed.' }
    Remove-Item -LiteralPath "$stage/src.zip"
    foreach ($patch in (Get-ChildItem patches/*.patch | Sort-Object Name)) {
        git -c core.autocrlf=false apply "--directory=$stage" $patch.FullName
        if ($LASTEXITCODE) { throw "Cannot apply $patch" }
    }
    $libs = "$stage/V2rayNG/app/libs"
    New-Item -ItemType Directory $libs -Force | Out-Null
    Copy-Item native/libs/libv2ray.aar $libs
    foreach ($abi in 'armeabi-v7a','arm64-v8a','x86','x86_64') {
        New-Item -ItemType Directory "$libs/$abi" -Force | Out-Null
        foreach ($lib in 'libhev-socks5-tunnel.so','libhevsockstun.so') {
            Copy-Item "native/libs/$abi/$lib" "$libs/$abi"
        }
    }
    if ($CheckOnly) { Write-Host "Patches and libraries staged at $stage"; return }
    $old = 'previous-' + [guid]::NewGuid().ToString('N')
    if (Test-Path .patched/v2rayNG) { Rename-Item -LiteralPath .patched/v2rayNG -NewName $old }
    try { Rename-Item -LiteralPath $stage -NewName v2rayNG }
    catch {
        if (Test-Path ".patched/$old") { Rename-Item -LiteralPath ".patched/$old" -NewName v2rayNG }
        throw
    }
    Write-Host "Prepared .patched/v2rayNG. Previous copy, if any: .patched/$old"
} finally { Pop-Location }
