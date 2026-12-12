param([string]$OwnerSid)
$ErrorActionPreference='Stop'
$identity=[Security.Principal.WindowsIdentity]::GetCurrent()
$admin=([Security.Principal.WindowsPrincipal]$identity).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if(!$OwnerSid){$OwnerSid=$identity.User.Value}
$null=New-Object Security.Principal.SecurityIdentifier($OwnerSid)
if(!$admin){
    $argsList='-NoProfile -ExecutionPolicy Bypass -File "{0}" -OwnerSid "{1}"' -f $PSCommandPath,$OwnerSid
    $p=Start-Process powershell.exe -Verb RunAs -ArgumentList $argsList -PassThru
    $null=$p.Handle;$p.WaitForExit()
    exit $p.ExitCode
}
$install=Join-Path $env:ProgramFiles 'Crate media'
$data=Join-Path $env:ProgramData 'Crate media'
$payload=Join-Path $PSScriptRoot 'payload.zip'
if(!(Test-Path -LiteralPath $payload)){throw 'payload.zip must be beside this installer.'}
foreach($folder in @($install,$data)){
    if((Test-Path -LiteralPath $folder) -and ((Get-Item -LiteralPath $folder).Attributes -band [IO.FileAttributes]::ReparsePoint)){throw 'Installation and private data folders cannot be links or junctions.'}
}
if(Get-Service CrateMedia -ErrorAction SilentlyContinue){Stop-Service CrateMedia; (Get-Service CrateMedia).WaitForStatus('Stopped',[TimeSpan]::FromSeconds(30))}
$null=New-Item -ItemType Directory -Force -Path $install,$data
Expand-Archive -LiteralPath $payload -DestinationPath $install -Force
# One owner and the service can read private settings. Other Windows users cannot.
$acl=New-Object Security.AccessControl.DirectorySecurity
$acl.SetAccessRuleProtection($true,$false)
foreach($sid in @($OwnerSid,'S-1-5-18','S-1-5-32-544')){
    $rule=New-Object Security.AccessControl.FileSystemAccessRule((New-Object Security.Principal.SecurityIdentifier($sid)),'FullControl','ContainerInherit,ObjectInherit','None','Allow');$acl.AddAccessRule($rule)
}
$rule=New-Object Security.AccessControl.FileSystemAccessRule((New-Object Security.Principal.SecurityIdentifier('S-1-5-19')),'Modify','ContainerInherit,ObjectInherit','None','Allow');$acl.AddAccessRule($rule)
Set-Acl -LiteralPath $data -AclObject $acl
$tools=Join-Path $install 'tools';$null=New-Item -ItemType Directory -Force -Path $tools
$ff=Get-Command ffmpeg.exe -ErrorAction SilentlyContinue
if(!$ff){
    $winget=Get-Command winget.exe -ErrorAction SilentlyContinue
    if(!$winget){throw 'Install FFmpeg first (winget install Gyan.FFmpeg), then run this installer again.'}
    & $winget.Source install --id Gyan.FFmpeg --exact --accept-source-agreements --accept-package-agreements --silent
    if($LASTEXITCODE -ne 0){throw 'FFmpeg installation did not finish. Install FFmpeg and run this installer again.'}
    $ff=Get-Command ffmpeg.exe -ErrorAction SilentlyContinue
    if(!$ff){$candidate=Get-ChildItem -LiteralPath (Join-Path $env:LOCALAPPDATA 'Microsoft/WinGet/Packages') -Filter ffmpeg.exe -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1;if($candidate){$ff=@{Source=$candidate.FullName}}}
}
if(!$ff){throw 'FFmpeg was not found. Install it, then run this installer again.'}
$source=Get-Item -LiteralPath $ff.Source
if($source.Target){$source=Get-Item -LiteralPath $source.Target}
$bin=$source.Directory.FullName
foreach($file in Get-ChildItem -LiteralPath $bin -File | Where-Object {$_.Name -in @('ffmpeg.exe','ffprobe.exe') -or $_.Extension -eq '.dll'}){[IO.File]::Copy($file.FullName,(Join-Path $tools $file.Name),$true)}
if(!(Test-Path -LiteralPath (Join-Path $tools 'ffprobe.exe'))){throw 'FFprobe must be installed alongside FFmpeg.'}
# Caddy is downloaded unmodified from its publisher and checked against a pinned digest.
$caddyZip=Join-Path $tools 'caddy.zip'
Invoke-WebRequest -UseBasicParsing 'https://github.com/caddyserver/caddy/releases/download/v2.11.9/caddy_2.11.9_windows_amd64.zip' -OutFile $caddyZip
if((Get-FileHash -LiteralPath $caddyZip -Algorithm SHA256).Hash -ne 'AD93112D335EE687100C4C9F11BCED16CA590377976B7FE7883882B9E797E472'){throw 'Caddy download checksum did not match. Installation stopped.'}
Expand-Archive -LiteralPath $caddyZip -DestinationPath (Join-Path $tools 'caddy') -Force
Remove-Item -LiteralPath $caddyZip
$settingsPath=Join-Path $data 'settings.json'
if(Test-Path -LiteralPath $settingsPath){$settings=Get-Content -LiteralPath $settingsPath -Raw | ConvertFrom-Json}else{$settings=[pscustomobject]@{public_url='';duckdns_name='';duckdns_token='';cache_limit_mb=2048}}
foreach($pair in @{ffmpeg=(Join-Path $tools 'ffmpeg.exe');ffprobe=(Join-Path $tools 'ffprobe.exe');caddy=(Join-Path $tools 'caddy/caddy.exe')}.GetEnumerator()){$settings|Add-Member -NotePropertyName $pair.Key -NotePropertyValue $pair.Value -Force}
[IO.File]::WriteAllText($settingsPath,($settings|ConvertTo-Json),(New-Object Text.UTF8Encoding($false)))
$exe=Join-Path $install 'crate-media.exe'
if(!(Get-Service CrateMedia -ErrorAction SilentlyContinue)){
    & sc.exe create CrateMedia binPath= ('"{0}" service' -f $exe) start= auto obj= 'NT AUTHORITY\LocalService' DisplayName= 'Crate media' | Out-Null
    if($LASTEXITCODE -ne 0){throw 'The Windows background service could not be created.'}
}
& sc.exe failure CrateMedia reset= 86400 actions= restart/5000/restart/15000/restart/60000 | Out-Null
foreach($port in @(80,443)){
    $name='Crate media HTTPS '+$port
    if(!(Get-NetFirewallRule -DisplayName $name -ErrorAction SilentlyContinue)){New-NetFirewallRule -DisplayName $name -Direction Inbound -Action Allow -Protocol TCP -LocalPort $port -Program (Join-Path $tools 'caddy/caddy.exe') -Profile Any | Out-Null}
}
$start=Join-Path ([Environment]::GetFolderPath('CommonPrograms')) 'Crate media';$null=New-Item -ItemType Directory -Force -Path $start
$shell=New-Object -ComObject WScript.Shell
$entries=@(
    @('Crate media',('-NoProfile -WindowStyle Hidden -Command "& '''+$exe+''' manage"')),
    @('Add media folders',('-NoProfile -ExecutionPolicy Bypass -File "'+(Join-Path $install 'scripts/add-media-folders.ps1')+'"')),
    @('Uninstall Crate media',('-NoProfile -ExecutionPolicy Bypass -File "'+(Join-Path $install 'scripts/uninstall.ps1')+'"'))
)
foreach($entry in $entries){$shortcut=$shell.CreateShortcut((Join-Path $start ($entry[0]+'.lnk')));$shortcut.TargetPath=Join-Path $PSHOME 'powershell.exe';$shortcut.Arguments=$entry[1];$shortcut.WorkingDirectory=$install;$shortcut.Save()}
Start-Service CrateMedia
(Get-Service CrateMedia).WaitForStatus('Running',[TimeSpan]::FromSeconds(30))
Write-Host 'Crate media installed. Open Crate media from the Windows Start menu.'
Write-Host 'Internet access stays off until you configure a secure address and router forwarding.'
