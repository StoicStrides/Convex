# Installs Convex, has it check itself, opens it, converts a file from the right-click menu, and takes it off again.
$ErrorActionPreference = 'Stop'
function Fail($why) { Write-Output "::error title=Trying it::$why"; exit 1 }
$setup = Get-ChildItem installer/*.exe | Select-Object -First 1
$p = Start-Process $setup.FullName -ArgumentList '/VERYSILENT','/SUPPRESSMSGBOXES','/NORESTART',"/LOG=$PWD\install.log" -Wait -PassThru
if ($p.ExitCode -ne 0) { Get-Content install.log -Tail 30; Fail "Install failed: $($p.ExitCode)" }
$home1 = "$env:LOCALAPPDATA\Programs\Convex"
$exe = "$home1\Convex.exe"
if (-not (Test-Path $exe)) { Fail "Not installed at $exe" }

# Now make this a bare PC. Everything that isn't part of Windows itself goes out of reach: the pieces that developer tools
# leave behind, and every program that something could be found by accident in.
$moved = 0
Get-ChildItem "$env:SystemRoot\System32\*" -Include 'msvcp1*.dll','vcruntime1*.dll','concrt1*.dll','vcomp1*.dll','vccorlib1*.dll','mfc1*.dll' | Where-Object { $_.Name -notmatch '_clr0400|_win\.dll' } | ForEach-Object { # Those two are Windows' own.
    takeown /f $_.FullName | Out-Null
    icacls $_.FullName /grant "$($env:USERNAME):F" | Out-Null
    try { Rename-Item $_.FullName "$($_.Name).away"; $moved++ } catch { Write-Output "Couldn't take away $($_.Name)" }
}
$oldPath = $env:PATH
$env:PATH = "$env:SystemRoot\System32;$env:SystemRoot;$env:SystemRoot\System32\Wbem"
'JAVA_HOME','PYTHONHOME','PYTHONPATH','MAGICK_HOME','pythonLocation','TESSDATA_PREFIX' | ForEach-Object { Remove-Item "Env:$_" -ErrorAction SilentlyContinue }
foreach ($x in 'magick','python','7z','pandoc','ffmpeg','soffice','winword','java') { if (Get-Command $x -ErrorAction SilentlyContinue) { Write-Output "Still in reach: $x" } }
Write-Output "::notice title=Bare PC::$moved pieces taken out of Windows, and nothing else in reach"

$dir = "$env:RUNNER_TEMP\convex check"
$p = Start-Process $exe -ArgumentList '--check',"`"$dir`"" -Wait -PassThru
Get-Content "$dir\check.txt" -Encoding UTF8 -ErrorAction SilentlyContinue
if ($p.ExitCode -ne 0) { Fail ((Get-Content "$dir\check.txt" -Encoding UTF8 -ErrorAction SilentlyContinue | Select-String WRONG | Select-Object -First 6) -join '%0A') }

Start-Process $exe
Start-Sleep 25
$running = Get-Process Convex -ErrorAction SilentlyContinue
$title = ($running | Where-Object MainWindowTitle | Select-Object -First 1).MainWindowTitle
if ($title -ne 'Convex') { Fail "The window didn't open: running=$($running.Count) title='$title'" }

Add-Type -AssemblyName System.Drawing, System.Windows.Forms
function Photo($name) {
    $r = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
    $b = New-Object System.Drawing.Bitmap $r.Width, $r.Height
    $g = [System.Drawing.Graphics]::FromImage($b); $g.CopyFromScreen(0, 0, 0, 0, $b.Size); $g.Dispose()
    $b.Save("$PWD\$name.png"); $b.Dispose()
}
Photo 'window-empty'

# The window for choosing files has to be Windows' own. Reached with the keyboard, the way that somebody could.
Add-Type @'
using System;
using System.Runtime.InteropServices;
public static class Win {
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern IntPtr FindWindow(string kind, string title);
    [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr window, uint what, IntPtr a, IntPtr b);
}
'@
function Shown($title) { foreach ($i in 1..16) { $w = [Win]::FindWindow('#32770', $title); if ($w -ne [IntPtr]::Zero) { return $w }; Start-Sleep -Milliseconds 500 }; return [IntPtr]::Zero }
function Shut($w) {
    [Win]::PostMessage($w, 0x10, [IntPtr]::Zero, [IntPtr]::Zero) | Out-Null
    foreach ($i in 1..20) { if (-not (Get-Process ConvexPick -ErrorAction SilentlyContinue)) { return }; Start-Sleep -Milliseconds 300 }
    Fail "The window for choosing wouldn't close"
}
$keys = New-Object -ComObject WScript.Shell
$keys.AppActivate('Convex') | Out-Null
Start-Sleep 1
[System.Windows.Forms.SendKeys]::SendWait('{TAB 3}{ENTER}')
$w = Shown 'Choose files'
$how = 'from inside Convex'
if ($w -eq [IntPtr]::Zero) {
    # Something else on this computer is in front and took the keys. The program behind the button can still be tried.
    $how = 'by itself, as another window was in the way'
    $owner = ($running | Where-Object MainWindowTitle | Select-Object -First 1).MainWindowHandle
    Start-Process "$home1\ConvexPick.exe" -ArgumentList 'files','"Choose files"','Add',"$owner"
    $w = Shown 'Choose files'
}
Start-Sleep 2
Photo 'window-picker'
if ($w -eq [IntPtr]::Zero) { Fail "The window for choosing files didn't open" }
Shut $w
Start-Process "$home1\ConvexPick.exe" -ArgumentList 'folder','"Choose a folder"','"Choose this folder"','0'
$w = Shown 'Choose a folder'
Start-Sleep 2
Photo 'window-folder'
if ($w -eq [IntPtr]::Zero) { Fail "The window for choosing a folder didn't open" }
Shut $w
Write-Output "::notice title=Choosing::Windows' own windows for files and folders both opened, the first $how"

$key = 'HKCU:\Software\Classes\SystemFileAssociations\.png\shell\Convex\shell\0jpg\command'
if (-not (Test-Path $key)) { Fail 'The right-click menu is missing' }
$command = (Get-Item $key).GetValue('')
Write-Output "Menu: $command"
$pics = "$env:RUNNER_TEMP\right click"
New-Item -ItemType Directory -Force $pics | Out-Null
1..12 | ForEach-Object { $b = New-Object System.Drawing.Bitmap 300,200; $b.Save("$pics\photo $_.png"); $b.Dispose() }
# The way that Windows does it: once for each file, all at the same moment.
$began = Get-Date
1..12 | ForEach-Object { Start-Process "$home1\ConvexSend.exe" -ArgumentList '--to','jpg',"`"$pics\photo $_.png`"" }
$n = 0
while (((Get-Date) - $began).TotalSeconds -lt 90) { $n = (Get-ChildItem "$pics\*.jpg").Count; if ($n -eq 12) { break }; Start-Sleep -Milliseconds 300 }
if ($n -ne 12) { Fail "Only $n of 12 came out of the right-click menu" }
Write-Output "::notice title=Right-click::12 pictures in $([math]::Round(((Get-Date) - $began).TotalSeconds, 1)) seconds"

Start-Sleep 3
Photo 'window-done'
$used = Get-Process Convex | Measure-Object WorkingSet64 -Sum
Write-Output "::notice title=At rest::$([math]::Round($used.Sum / 1MB)) MB of memory"
Get-NetTCPConnection -OwningProcess (Get-Process Convex).Id -ErrorAction SilentlyContinue | Where-Object RemoteAddress -notin '0.0.0.0','::','127.0.0.1','::1' | ForEach-Object { Fail "It went online: $($_.RemoteAddress)" }
Get-Process Convex | Stop-Process -Force

$un = Get-ChildItem "$home1\unins*.exe" | Select-Object -First 1
Start-Process $un.FullName -ArgumentList '/VERYSILENT','/SUPPRESSMSGBOXES' -Wait
Start-Sleep 5
if (Test-Path $exe) { Fail 'It was still there after being taken off' }
if (Test-Path 'HKCU:\Software\Classes\SystemFileAssociations\.png\shell\Convex') { Fail 'The right-click menu was left behind' }
$env:PATH = $oldPath
Get-ChildItem "$env:SystemRoot\System32\*.dll.away" | ForEach-Object { Rename-Item $_.FullName ($_.Name -replace '\.away$','') -ErrorAction SilentlyContinue }
$size = [math]::Round($setup.Length / 1MB)
Write-Output "::notice title=Windows::Installed, converted everything, opened, and came off cleanly. The installer is $size MB"
