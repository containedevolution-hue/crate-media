$ErrorActionPreference='Stop'
$admin=([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if(!$admin){Start-Process powershell.exe -Verb RunAs -ArgumentList ('-NoProfile -ExecutionPolicy Bypass -File "{0}"' -f $PSCommandPath);exit}
Add-Type -AssemblyName System.Windows.Forms
$form=New-Object Windows.Forms.Form;$form.Text='Crate media — Add media folder';$form.Width=490;$form.Height=210;$form.StartPosition='CenterScreen';$form.FormBorderStyle='FixedDialog';$form.MaximizeBox=$false
$label=New-Object Windows.Forms.Label;$label.Text='Choose the collection type, then select its folder. The service receives read-only access to that folder.';$label.SetBounds(20,15,435,45);$form.Controls.Add($label)
$kind=New-Object Windows.Forms.ComboBox;$kind.DropDownStyle='DropDownList';$kind.Items.AddRange(@('Movies','TV Shows','Music','Games'));$kind.SelectedIndex=0;$kind.SetBounds(20,65,200,30);$form.Controls.Add($kind)
$button=New-Object Windows.Forms.Button;$button.Text='Choose folder';$button.SetBounds(245,65,185,30);$form.Controls.Add($button)
$button.Add_Click({
    $picker=New-Object Windows.Forms.FolderBrowserDialog;$picker.Description='Choose the media folder Crate media may read';$picker.ShowNewFolderButton=$false
    if($picker.ShowDialog() -ne 'OK'){return}
    try{
        $path=(Resolve-Path -LiteralPath $picker.SelectedPath).Path
        if($path -eq [IO.Path]::GetPathRoot($path)){throw 'Choose a media folder rather than a whole drive.'}
        $data=Join-Path $env:ProgramData 'Crate media'
        if($path.StartsWith($data,[StringComparison]::OrdinalIgnoreCase) -or $data.StartsWith($path.TrimEnd('\')+'\',[StringComparison]::OrdinalIgnoreCase)){throw 'Choose a separate media folder.'}
        $acl=Get-Acl -LiteralPath $path
        $rule=New-Object Security.AccessControl.FileSystemAccessRule((New-Object Security.Principal.SecurityIdentifier('S-1-5-19')),'ReadAndExecute','ContainerInherit,ObjectInherit','None','Allow');$acl.AddAccessRule($rule);Set-Acl -LiteralPath $path -AclObject $acl
        $key=(Get-Content -LiteralPath (Join-Path $data 'owner.key') -Raw).Trim()
        $body=@{path=$path;kind=@('movies','tv','music','games')[$kind.SelectedIndex]}|ConvertTo-Json
        $null=Invoke-RestMethod 'http://127.0.0.1:43821/api/v1/admin/roots' -Method Post -Headers @{'x-crate-owner'=$key} -ContentType application/json -Body $body
        [Windows.Forms.MessageBox]::Show('Folder added. Crate media is reading the collection. Originals stay in place.','Crate media')|Out-Null
    }catch{[Windows.Forms.MessageBox]::Show($_.Exception.Message,'Crate media')|Out-Null}
})
$form.ShowDialog()|Out-Null
