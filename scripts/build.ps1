param(
    [ValidateSet('Setup','Prepare','Debug','Release','Test','All')]
    [string]$Action = 'Debug',
    [string]$Sdk = 'D:\Android\Sdk',
    [string]$GradleHome = 'D:\Android\Gradle',
    [switch]$Offline
)
$ErrorActionPreference = 'Stop'
$env:ANDROID_HOME = $Sdk
$env:GRADLE_USER_HOME = $GradleHome
if (!$env:JAVA_HOME) { $env:JAVA_HOME = [Environment]::GetEnvironmentVariable('JAVA_HOME','User') }
if (!(Test-Path "$env:JAVA_HOME\bin\javac.exe")) { throw 'Set JAVA_HOME to JDK 21.' }
$originalPath = $env:Path
Push-Location (Split-Path $PSScriptRoot)
try {
    $properties = Join-Path $PWD 'local.properties'
    $encoding = [Text.Encoding]::GetEncoding(28591)
    $content = if (Test-Path $properties) { [IO.File]::ReadAllText($properties,$encoding) } else { '' }
    $sdkLine = 'sdk.dir=' + $Sdk.Replace('\','/')
    if ($Action -eq 'Setup') {
        & "$Sdk\cmdline-tools\latest\bin\sdkmanager.bat" "--sdk_root=$Sdk" 'platforms;android-36' 'platforms;android-37.1' 'build-tools;37.0.0' 'cmake;3.22.1' 'ndk;28.2.13676358' 'ndk;30.0.16248370' 'platform-tools'
        if ($LASTEXITCODE) { throw 'SDK installation failed' }
        if ($content -match '(?m)^sdk\.dir=') {
            $content = $content -replace '(?m)^sdk\.dir=[^\r\n]*',$sdkLine
        } else { $content += "`r`n$sdkLine`r`n" }
        [IO.File]::WriteAllText($properties,$content,$encoding)
        return
    }
    if ($Action -eq 'Prepare') {
        & "$PSScriptRoot\prepare.ps1"
        return
    }
    if (($content -split '\r?\n') -notcontains $sdkLine) { throw 'Run build.ps1 Setup first.' }
    if (!(Test-Path '.patched/v2rayNG/V2rayNG/app/libs/libv2ray.aar')) { throw 'Run build.ps1 Prepare first.' }
    $tasks = @('--console=plain','--max-workers=6')
    if ($Offline) { $tasks += '--offline' }
    if ($Action -in 'Debug','All') { $tasks += ':app:assembleDebug' }
    if ($Action -in 'Test','All') {
        # RootProcessRunnerTest invokes sh, sleep, yes and head on the host.
        $gitBin = Split-Path (Get-Command git.exe).Source
        $unix = Join-Path (Split-Path $gitBin) 'usr\bin'
        if (Test-Path "$unix\sh.exe") { $env:Path = "$unix;$originalPath" }
        if (!(Get-Command sh.exe -ErrorAction SilentlyContinue)) { throw 'Install Git for Windows with Git Bash.' }
        $tasks += ':cmhr-core:testDebugUnitTest',':engine-v2rayng:testDebugUnitTest',':v2rayng:testPlaystoreDebugUnitTest'
    }
    if ($Action -in 'Release','All') {
        if ($content -notmatch '(?m)^CMHR_SIGNING_STORE_FILE=\S') { throw 'Missing release signing configuration.' }
        $tasks += ':app:assembleRelease'
    }
    & .\gradlew.bat @tasks
    if ($LASTEXITCODE) { throw 'Gradle failed.' }
    if ($Action -in 'Release','All') {
        & "$Sdk\build-tools\37.0.0\apksigner.bat" verify --print-certs app/build/outputs/apk/release/app-release.apk
        if ($LASTEXITCODE) { throw 'APK signature verification failed.' }
    }
} finally {
    $env:Path = $originalPath
    Pop-Location
}
