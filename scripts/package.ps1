param([switch]$SkipBuild)
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
Push-Location $root
try{
    if(!$SkipBuild){
        Push-Location web
        try{& npm.cmd ci;if($LASTEXITCODE -ne 0){throw 'npm install failed.'};& npm.cmd run build;if($LASTEXITCODE -ne 0){throw 'Browser build failed.'}}finally{Pop-Location}
        & cargo.exe build --release --locked
        if($LASTEXITCODE -ne 0){throw 'Server build failed.'}
    }
    if(!(Test-Path -LiteralPath licenses/android/INDEX.md) -or !(Test-Path -LiteralPath licenses/rust/INDEX.md)){throw 'Collect dependency notices before packaging.'}
    $stage=Join-Path $root 'dist/windows';$setup=Join-Path $root 'dist/setup'
    foreach($path in @($stage,$setup)){
        $expected=[IO.Path]::GetFullPath($path);$dist=[IO.Path]::GetFullPath((Join-Path $root dist))
        if(!$expected.StartsWith($dist+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){throw 'Packaging path escaped dist.'}
        if(Test-Path -LiteralPath $expected){if((Get-Item -LiteralPath $expected).Attributes -band [IO.FileAttributes]::ReparsePoint){throw 'Packaging directory cannot be a junction.'};Remove-Item -LiteralPath $expected -Recurse -Force}
        $null=New-Item -ItemType Directory -Force -Path $expected
    }
    Copy-Item -LiteralPath target/release/crate-media.exe -Destination $stage
    Copy-Item -LiteralPath scripts/open-library.cmd -Destination (Join-Path $stage 'Open Crate media.cmd')
    Copy-Item -LiteralPath web/dist -Destination (Join-Path $stage web) -Recurse
    foreach($name in @('README.md','LICENSE','NOTICE','THIRD_PARTY_NOTICES.md','artwork','licenses','docs','scripts')){Copy-Item -LiteralPath $name -Destination $stage -Recurse}
    $portable=Join-Path $root 'dist/Crate-media-Windows-x64.zip'
    Compress-Archive -Path (Join-Path $stage '*') -DestinationPath $portable -Force
    Copy-Item -LiteralPath $portable -Destination (Join-Path $setup payload.zip) -Force
    Copy-Item -LiteralPath scripts/install.ps1,scripts/Install.cmd -Destination $setup -Force
    $installer=Join-Path $root 'dist/Crate-media-Setup.exe'
    $env:CRATE_INSTALL_PAYLOAD=Join-Path $setup 'payload.zip'
    try{
        & cargo.exe build --release --locked --features installer --bin crate-media-setup
        if($LASTEXITCODE -ne 0){throw 'Windows installer build failed.'}
        Copy-Item -LiteralPath target/release/crate-media-setup.exe -Destination $installer -Force
    }finally{Remove-Item Env:CRATE_INSTALL_PAYLOAD -ErrorAction SilentlyContinue}
    Write-Host 'Windows installer and portable ZIP built in dist.'
}finally{Pop-Location}
