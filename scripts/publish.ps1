param([Parameter(Mandatory=$true)][ValidatePattern('^\d+\.\d+\.\d+$')][string]$Version,[string]$NotesFile)
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
Push-Location $root
try{
    if((& git branch --show-current) -ne 'main'){throw 'Publish from main.'}
    if(& git status --porcelain){throw 'Commit owned changes before publishing.'}
    & git fetch origin main
    if($LASTEXITCODE -ne 0){throw 'Cannot verify pushed main.'}
    $commit=(& git rev-parse HEAD).Trim();$remote=(& git rev-parse origin/main).Trim()
    if($commit -ne $remote){throw 'Push main before publishing.'}
    $cargo=Get-Content -LiteralPath Cargo.toml -Raw
    if($cargo -notmatch ('version\s*=\s*"'+[regex]::Escape($Version)+'"')){throw 'Version does not match Cargo.toml.'}
    & (Join-Path $PSScriptRoot package.ps1)
    & (Join-Path $PSScriptRoot build-android.ps1)
    if(& git status --porcelain){throw 'Build changed source; review and commit before publishing.'}
    $artifacts=@('Crate-media-Setup.exe','Crate-media-Windows-x64.zip','Crate-media-Android.apk')
    $hashes=foreach($name in $artifacts){$hash=Get-FileHash -LiteralPath (Join-Path dist $name) -Algorithm SHA256;'{0}  {1}' -f $hash.Hash.ToLowerInvariant(),$name}
    [IO.File]::WriteAllLines((Join-Path $root 'dist/SHA256SUMS.txt'),$hashes)
    $receipt=@{version=$Version;source_commit=$commit;built_utc=[DateTime]::UtcNow.ToString('o');artifacts=@($hashes)}|ConvertTo-Json
    [IO.File]::WriteAllText((Join-Path $root 'dist/release.json'),$receipt)
    $notes=@"
Crate media $Version preview: standalone Windows media server, browser player and native Android player.

Movies, shows/seasons, music, playlists, queues, playback progress, manual artwork, local device approval, direct streaming and local stream preparation. Originals stay in place. Apache 2.0 source, dependency notices and setup directions are included.

Run the Windows installer on the home computer. The installer requires administrator approval and internet access to obtain local FFmpeg/Caddy components. Windows publisher signing is not included in this first release. Android is signed with the project's release key.

Remote use requires a public HTTPS hostname, router forwarding and device pairing. No hosted relay or preconfigured hostname is included. Read docs/install.md before setup.

Builds and scoped security checks are complete. Phone playback and the experience walkthrough remain for the owner. This is a preview, not a claim of validation on every codec or device.

Source commit: $commit
"@
    if($NotesFile){$notes=[IO.File]::ReadAllText((Resolve-Path -LiteralPath $NotesFile).Path)+"`r`n`r`nSource commit: $commit`r`n"}
    $notesPath=Join-Path $root 'dist/release-notes.md';[IO.File]::WriteAllText($notesPath,$notes)
    $upload=@($artifacts|ForEach-Object {Join-Path dist $_})+@('dist/SHA256SUMS.txt','dist/release.json')
    & gh.exe release create ('v'+$Version) @upload --repo containedevolution-hue/crate-media --target $commit --title ('Crate media '+$Version+' preview') --notes-file $notesPath --prerelease
    if($LASTEXITCODE -ne 0){throw 'GitHub release publication failed.'}
}finally{Pop-Location}
