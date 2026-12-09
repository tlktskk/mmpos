# Install mmPOS Print Helper for the current user (no admin needed)
$ErrorActionPreference = 'Stop'
$Dir = Join-Path $env:LOCALAPPDATA 'mmPOS\print'
New-Item -ItemType Directory -Force -Path $Dir | Out-Null
$src = if ($PSScriptRoot) { Join-Path $PSScriptRoot 'mmpos-print.ps1' } else { '' }
if ($src -and (Test-Path $src)) { Copy-Item $src (Join-Path $Dir 'mmpos-print.ps1') -Force }
else { Invoke-WebRequest -UseBasicParsing 'https://tlktskk.github.io/mmpos/print/mmpos-print.ps1' -OutFile (Join-Path $Dir 'mmpos-print.ps1') }
$vbs = Join-Path $Dir 'start.vbs'
$ps = Join-Path $Dir 'mmpos-print.ps1'
Set-Content -Path $vbs -Encoding ASCII -Value "CreateObject(""WScript.Shell"").Run ""powershell.exe -NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File """"$ps"""""", 0, False"
$sh = New-Object -ComObject WScript.Shell
$lnk = $sh.CreateShortcut((Join-Path ([Environment]::GetFolderPath('Startup')) 'mmPOS Print Helper.lnk'))
$lnk.TargetPath = "$env:WINDIR\System32\wscript.exe"; $lnk.Arguments = "`"$vbs`""; $lnk.WorkingDirectory = $Dir; $lnk.Description = 'mmPOS Print Helper'; $lnk.Save()
# restart if running
Get-CimInstance Win32_Process -Filter "Name='powershell.exe'" | Where-Object { $_.CommandLine -like '*mmpos-print.ps1*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
Start-Sleep -Milliseconds 500
Start-Process "$env:WINDIR\System32\wscript.exe" -ArgumentList "`"$vbs`""
Start-Sleep -Seconds 2
try { $p = Invoke-RestMethod 'http://localhost:9123/ping' -TimeoutSec 3; Write-Host "OK - mmPOS Print Helper is running" -ForegroundColor Green } catch { Write-Host "Installed, but helper did not answer yet: $($_.Exception.Message)" -ForegroundColor Yellow }
