$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
$private=Join-Path $env:LOCALAPPDATA 'Crate media/signing';$null=New-Item -ItemType Directory -Force -Path $private
$key=Join-Path $private 'android-release.jks';$passwordFile=Join-Path $private 'password.txt'
if(!(Test-Path -LiteralPath $key)){
    $rng=[Security.Cryptography.RandomNumberGenerator]::Create();$bytes=New-Object byte[] 32;$rng.GetBytes($bytes);$rng.Dispose();$password=[Convert]::ToBase64String($bytes)
    [IO.File]::WriteAllText($passwordFile,$password)
    $sid=[Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    & icacls.exe $private /inheritance:r /grant:r ('*'+$sid+':(OI)(CI)F') '*S-1-5-18:(OI)(CI)F' | Out-Null
    $env:CRATE_KEY_PASSWORD=$password
    & keytool.exe -genkeypair -keystore $key -alias crate-media -keyalg RSA -keysize 4096 -validity 10000 -dname 'CN=Crate media, O=Crate media' -storepass:env CRATE_KEY_PASSWORD -keypass:env CRATE_KEY_PASSWORD
    if($LASTEXITCODE -ne 0){throw 'Android key creation failed.'}
}
if(!(Test-Path -LiteralPath $passwordFile)){throw 'The existing release key needs its original private password file.'}
$env:CRATE_KEYSTORE=$key;$env:CRATE_KEY_PASSWORD=[IO.File]::ReadAllText($passwordFile)
Push-Location (Join-Path $root android)
try{
    & .\gradlew.bat :app:assembleRelease --console=plain
    if($LASTEXITCODE -ne 0){throw 'Android release build failed.'}
    $sdk=(Get-Content -LiteralPath local.properties|Where-Object {$_ -match '^sdk.dir='}) -replace '^sdk.dir=',''
    $sdk=$sdk.Replace('\\','\').Replace('\:',':')
    $signer=Join-Path $sdk 'build-tools/36.0.0/apksigner.bat'
    & $signer verify --verbose app/build/outputs/apk/release/app-release.apk
    if($LASTEXITCODE -ne 0){throw 'APK signature verification failed.'}
    $null=New-Item -ItemType Directory -Force -Path (Join-Path $root dist)
    Copy-Item -LiteralPath app/build/outputs/apk/release/app-release.apk -Destination (Join-Path $root 'dist/Crate-media-Android.apk') -Force
}finally{Pop-Location;Remove-Item Env:CRATE_KEYSTORE,Env:CRATE_KEY_PASSWORD -ErrorAction SilentlyContinue}
