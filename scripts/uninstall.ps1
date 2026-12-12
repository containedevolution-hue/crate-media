$ErrorActionPreference='Stop'
$admin=([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if(!$admin){Start-Process powershell.exe -Verb RunAs -ArgumentList ('-NoProfile -ExecutionPolicy Bypass -File "{0}"' -f $PSCommandPath);exit}
if(Get-Service CrateMedia -ErrorAction SilentlyContinue){Stop-Service CrateMedia;(Get-Service CrateMedia).WaitForStatus('Stopped',[TimeSpan]::FromSeconds(30));& sc.exe delete CrateMedia|Out-Null}
Get-NetFirewallRule -DisplayName 'Crate media HTTPS *' -ErrorAction SilentlyContinue|Remove-NetFirewallRule
$install=[IO.Path]::GetFullPath((Join-Path $env:ProgramFiles 'Crate media'))
if((Split-Path -Parent $PSScriptRoot) -ne $install){throw 'Run the uninstaller from the installed Crate media folder.'}
$links=Join-Path ([Environment]::GetFolderPath('CommonPrograms')) 'Crate media'
if(Test-Path -LiteralPath $links){$resolved=(Resolve-Path -LiteralPath $links).Path;if($resolved -ne $links){throw 'Unexpected shortcut path.'};Remove-Item -LiteralPath $links -Recurse -Force}
if((Resolve-Path -LiteralPath $install).Path -ne $install){throw 'Unexpected installation path.'}
Remove-Item -LiteralPath $install -Recurse -Force
Write-Host 'Crate media removed. Media files and the private ProgramData library/settings were preserved. Folder read permissions were preserved; remove Local Service access in Windows Security if desired.'
