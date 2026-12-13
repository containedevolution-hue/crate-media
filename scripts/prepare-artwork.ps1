$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.Drawing
$root=Split-Path -Parent $PSScriptRoot
$folder=Join-Path $root artwork
$original=[Drawing.Image]::FromFile((Join-Path $folder 'crate-media-original.png'))
function IconPng([int]$size,[double]$padding=0){
    $bitmap=New-Object Drawing.Bitmap($size,$size)
    $graphics=[Drawing.Graphics]::FromImage($bitmap)
    try{
        $graphics.Clear([Drawing.Color]::White)
        $graphics.InterpolationMode=[Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
        $inset=[int]($size*$padding)
        $graphics.DrawImage($original,$inset,$inset,($size-2*$inset),($size-2*$inset))
        $stream=New-Object IO.MemoryStream
        try{$bitmap.Save($stream,[Drawing.Imaging.ImageFormat]::Png);return ,$stream.ToArray()}finally{$stream.Dispose()}
    }finally{$graphics.Dispose();$bitmap.Dispose()}
}
try{
    [IO.File]::WriteAllBytes((Join-Path $folder 'icon-192.png'),(IconPng 192))
    [IO.File]::WriteAllBytes((Join-Path $folder 'android-512.png'),(IconPng 512 0.13))
    $sizes=@(16,24,32,48,64,128,256)
    $images=@($sizes|ForEach-Object {,[byte[]](IconPng $_)})
    $output=[IO.File]::Create((Join-Path $folder 'crate-media.ico'))
    $writer=New-Object IO.BinaryWriter($output)
    try{
        $writer.Write([uint16]0);$writer.Write([uint16]1);$writer.Write([uint16]$sizes.Count)
        $offset=6+16*$sizes.Count
        for($i=0;$i -lt $sizes.Count;$i++){
            $n=if($sizes[$i] -eq 256){0}else{$sizes[$i]}
            $writer.Write([byte]$n);$writer.Write([byte]$n);$writer.Write([byte]0);$writer.Write([byte]0)
            $writer.Write([uint16]1);$writer.Write([uint16]32);$writer.Write([uint32]$images[$i].Length);$writer.Write([uint32]$offset)
            $offset+=$images[$i].Length
        }
        foreach($png in $images){$writer.Write([byte[]]$png)}
    }finally{$writer.Dispose();$output.Dispose()}
}finally{$original.Dispose()}
Write-Output 'Prepared Crate media browser, Android and Windows artwork.'
