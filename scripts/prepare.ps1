param([switch]$CheckOnly)
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot)
try {
    $upstream = 'upstream/v2rayNG'
    $hev = (git -C $upstream rev-parse HEAD:hev-socks5-tunnel)
    $xray = (git -C $upstream rev-parse HEAD:AndroidLibXrayLite)
    if (!$hev -or !$xray) { throw 'Initialize the upstream submodules first.' }
    if ((Get-Content native/libs/.hev-commit) -ne "$hev-30.0.16248370") { throw 'Rebuild HEV for this upstream revision.' }
    if ($xray -eq '76a6e2172210613fcb4aa32b6de55bcd9452ce43') {
        $aar = 'native/libs/libv2ray.aar'
        $expected = 'E56EC3B06485FE7B37AF26948673951EDF719C50D6BBC618B8539045952ADDE4'
        if (!(Test-Path $aar)) {
            $tmp = "$aar.$([guid]::NewGuid().ToString('N')).tmp"
            curl.exe -fL --retry 3 -o $tmp https://github.com/2dust/AndroidLibXrayLite/releases/download/v26.10.21/libv2ray.aar
            if ($LASTEXITCODE -or (Get-FileHash $tmp).Hash -ne $expected) { throw 'Xray download or checksum failed.' }
            Move-Item -LiteralPath $tmp -Destination $aar
            'v26.10.21' | Set-Content native/libs/.libv2ray-tag -Encoding ascii
        }
        if ((Get-FileHash $aar).Hash -ne $expected) { throw 'Unexpected Xray AAR for v26.10.21.' }
    } else {
        $tag = Get-Content native/libs/.libv2ray-tag
        $refs = git ls-remote --tags https://github.com/2dust/AndroidLibXrayLite "refs/tags/$tag" "refs/tags/$tag^{}"
        if ($LASTEXITCODE -or !($refs -match "^$xray\s")) { throw 'Xray tag mismatch.' }
    }
    $stage = '.patched/stage-' + [guid]::NewGuid().ToString('N')
    $dir = New-Item -ItemType Directory -Path $stage -Force
    git -c core.autocrlf=false -C $upstream archive --format=zip "--output=$($dir.FullName)\src.zip" HEAD V2rayNG/app
    if ($LASTEXITCODE) { throw 'Failed to export upstream sources.' }
    tar.exe -xf "$stage/src.zip" -C $stage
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
