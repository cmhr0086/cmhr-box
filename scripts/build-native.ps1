param([string]$Sdk='D:\Android\Sdk', [switch]$CheckOnly)
$ErrorActionPreference='Stop'
$root = Split-Path $PSScriptRoot
$up = Join-Path $root 'upstream/v2rayNG'
$ndkVersion = '30.0.16248370'
$ndk = Join-Path $Sdk "ndk/$ndkVersion/ndk-build.cmd"
if (!(Test-Path $ndk)) { throw 'Run build.ps1 Setup first.' }
$rev = git -C $up rev-parse HEAD:hev-socks5-tunnel
if (!$rev -or (git -C "$up/hev-socks5-tunnel" rev-parse HEAD) -ne $rev) { throw 'Initialize pinned HEV submodules first.' }
$subs = git -C "$up/hev-socks5-tunnel" submodule status --recursive
if ($LASTEXITCODE -or ($subs -match '^[+U-]')) { throw 'Check nested HEV submodules.' }
$source = Get-Content -Raw "$up/compile-hevtun.sh"
$exec = [regex]::Match($source,"(?s)<<'EXECMK'\r?\n(.+?)\r?\nEXECMK")
if (!$exec.Success) { throw 'Review updated upstream compile-hevtun.sh.' }
$stage = New-Item -ItemType Directory -Path "$root/native/hev-$([guid]::NewGuid().ToString('N').Substring(0,8))" -Force
Push-Location $stage.FullName
try {
    robocopy "$up/hev-socks5-tunnel" jni/hev-socks5-tunnel /E /XF .git .DS_Store /XD .git /NP /NFL /NDL /R:1 /W:1
    if ($LASTEXITCODE -ge 8) { throw 'HEV source copy failed.' }
    # Windows checkouts can contain plain text in place of symlinked headers.
    foreach ($sub in '.', 'src/core', 'third-part/hev-task-system', 'third-part/yaml', 'third-part/lwip') {
        $repo = "$up/hev-socks5-tunnel/$sub"
        $headers = git -C $repo ls-files -s -- include
        if ($LASTEXITCODE) { throw "Cannot read $repo" }
        foreach ($line in $headers) {
            if ($line -notmatch '^120000 .*\t(.+\.h)$') { continue }
            $file = $Matches[1]
            $link = git -C $repo show "HEAD:$file"
            $out = Join-Path $stage.FullName "jni/hev-socks5-tunnel/$sub/$file"
            $target = [IO.Path]::GetFullPath((Join-Path (Split-Path $out) $link))
            if (!$target.StartsWith($stage.FullName + '\')) { throw "Invalid header link $file" }
            Copy-Item -LiteralPath $target -Destination $out -Force
        }
    }
    'include $(call all-subdir-makefiles)' | Set-Content jni/Android.mk -Encoding ascii
    $exec.Groups[1].Value | Set-Content jni/exec.mk -Encoding ascii
    $abis = 'armeabi-v7a arm64-v8a x86 x86_64'
    $common = @('-j6','NDK_PROJECT_PATH=.',"APP_ABI=$abis",'APP_PLATFORM=android-24',
        'APP_LDFLAGS=-Wl,--build-id=none -Wl,--hash-style=gnu',"REV_ID=$($rev.Substring(0,8))",'APP_SHORT_COMMANDS=true')
    & $ndk @common 'APP_BUILD_SCRIPT=jni/Android.mk' 'APP_CFLAGS=-O3 -DPKGNAME=com/v2ray/ang/service' 'APP_MODULES=hev-socks5-tunnel'
    if ($LASTEXITCODE) { throw 'HEV JNI build failed.' }
    & $ndk @common 'APP_BUILD_SCRIPT=jni/exec.mk' 'APP_CFLAGS=-O3' 'NDK_OUT=obj-exec' 'NDK_LIBS_OUT=libs-exec'
    if ($LASTEXITCODE) { throw 'HEV executable build failed.' }
    foreach ($abi in $abis.Split(' ')) {
        if (!(Test-Path "libs/$abi/libhev-socks5-tunnel.so")) { throw "Missing JNI library for $abi" }
        Copy-Item "libs-exec/$abi/hevsockstun" "libs/$abi/libhevsockstun.so"
    }
    if (!$CheckOnly) {
        foreach ($abi in $abis.Split(' ')) {
            New-Item -ItemType Directory "$root/native/libs/$abi" -Force | Out-Null
            Copy-Item "libs/$abi/*.so" "$root/native/libs/$abi" -Force
        }
        "$rev-$ndkVersion" | Set-Content "$root/native/libs/.hev-commit" -Encoding ascii
    }
    Write-Host "Built HEV in $stage"
} finally { Pop-Location }
