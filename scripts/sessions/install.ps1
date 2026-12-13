$ErrorActionPreference = 'Stop'
$local = Join-Path $env:LOCALAPPDATA 'Listening Inbox\app'
if ($PSScriptRoot -ne $local) {
    $null = New-Item -ItemType Directory -Path $local -Force
    Get-ChildItem -LiteralPath $PSScriptRoot -File | Copy-Item -Destination $local -Force
    & (Join-Path $local 'install.ps1')
    return
}
Set-Location -LiteralPath $PSScriptRoot
if (!(Test-Path -LiteralPath '.venv\Scripts\python.exe')) {
    python -m venv .venv
    if ($LASTEXITCODE) { throw 'Could not prepare Python.' }
}
& .\.venv\Scripts\python.exe -m pip install --disable-pip-version-check pywin32==312 waitress==3.0.2
if ($LASTEXITCODE) { throw 'Could not install Windows audio support.' }
& .\.venv\Scripts\python.exe -m compileall -q inbox.py reader.py phone.py sessions.py providers.py media_tools.py
if ($LASTEXITCODE) { throw 'Could not build Listening Inbox.' }
$interpreter = Join-Path $PSScriptRoot '.venv\Scripts\pythonw.exe'
$windowsShell = New-Object -ComObject WScript.Shell
function Add-InboxShortcut($folder, $title, $file) {
    $path = Join-Path ([Environment]::GetFolderPath($folder)) "$title.lnk"
    $shortcut = $windowsShell.CreateShortcut($path)
    $shortcut.TargetPath = $interpreter
    $shortcut.Arguments = '"' + (Join-Path $PSScriptRoot $file) + '"'
    $shortcut.WorkingDirectory = $PSScriptRoot
    $shortcut.Save()
}
# Retire only the previous launcher shortcuts for this user.
foreach ($name in @('Crate Sessions','Listening Inbox')) {
    $link = Join-Path ([Environment]::GetFolderPath('Programs')) "$name.lnk"
    if (Test-Path -LiteralPath $link) {
        $entry = $windowsShell.CreateShortcut($link)
        $previous = $entry.Arguments.Trim('"')
        if ($previous -in @((Join-Path $local 'listen.py'),(Join-Path $env:USERPROFILE 'Listening Inbox\listen.py')) -and
            $entry.TargetPath -eq (Join-Path (Split-Path $previous) '.venv\Scripts\pythonw.exe')) {
            Remove-Item -LiteralPath $link
        }
    }
}
Add-InboxShortcut 'Startup' 'Listening Inbox Collector' 'inbox.py'
Add-InboxShortcut 'Startup' 'Listening Inbox Phone' 'phone.py'
Start-Process -FilePath $interpreter -ArgumentList 'phone.py' -WorkingDirectory $PSScriptRoot -WindowStyle Hidden
Start-Process -FilePath $interpreter -ArgumentList 'inbox.py' -WorkingDirectory $PSScriptRoot -WindowStyle Hidden
