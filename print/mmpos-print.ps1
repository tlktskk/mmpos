# mmPOS Print Helper - receives print jobs from mmPOS (mmpos.pages.dev) and sends them to a network receipt printer (port 9100)
$ErrorActionPreference = 'Stop'
$Port = 9123
$Allowed = @('https://mmpos.pages.dev', 'https://tlktskk.github.io', 'https://kruapos.netlify.app')
$LogFile = Join-Path $PSScriptRoot 'print.log'
function Log($m) { try { "$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')  $m" | Out-File -FilePath $LogFile -Append -Encoding utf8 } catch {} }

$L = New-Object System.Net.HttpListener
$L.Prefixes.Add("http://localhost:$Port/")
try { $L.Start() } catch { Log "start failed (already running?): $($_.Exception.Message)"; exit }
Log "started on port $Port"

while ($L.IsListening) {
  try { $ctx = $L.GetContext() } catch { break }
  $q = $ctx.Request; $r = $ctx.Response
  $origin = $q.Headers['Origin']
  $okOrigin = $origin -and ($Allowed -contains $origin)
  if ($okOrigin) { $r.AddHeader('Access-Control-Allow-Origin', $origin); $r.AddHeader('Vary', 'Origin') }
  $r.AddHeader('Access-Control-Allow-Methods', 'GET, POST, OPTIONS')
  $r.AddHeader('Access-Control-Allow-Headers', 'Content-Type')
  $r.AddHeader('Access-Control-Allow-Private-Network', 'true')
  $code = 200; $out = '{"ok":true,"app":"mmPOS-print","v":1}'
  try {
    if ($q.HttpMethod -eq 'OPTIONS') { $out = '' }
    elseif ($q.HttpMethod -eq 'POST' -and $q.Url.AbsolutePath -eq '/print') {
      if (-not $okOrigin) { throw 'origin not allowed' }
      $sr = New-Object System.IO.StreamReader($q.InputStream, [System.Text.Encoding]::UTF8)
      $body = $sr.ReadToEnd() | ConvertFrom-Json
      $ip = [string]$body.ip; $pp = [int]$body.port
      if ($ip -notmatch '^(192\.168|10|172\.(1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}(\.\d{1,3})?$') { throw "printer IP must be a local network address ($ip)" }
      if ($pp -lt 1 -or $pp -gt 65535) { $pp = 9100 }
      $bytes = [Convert]::FromBase64String([string]$body.data)
      $c = New-Object System.Net.Sockets.TcpClient
      $ar = $c.BeginConnect($ip, $pp, $null, $null)
      if (-not $ar.AsyncWaitHandle.WaitOne(3000)) { $c.Close(); throw "cannot reach printer $($ip):$pp" }
      $c.EndConnect($ar)
      $s = $c.GetStream(); $s.Write($bytes, 0, $bytes.Length); $s.Flush()
      Start-Sleep -Milliseconds 300; $c.Close()
      Log "printed $($bytes.Length) bytes to $($ip):$pp"
    }
  } catch {
    $code = 500; $out = (@{ ok = $false; error = "$($_.Exception.Message)" } | ConvertTo-Json -Compress); Log "error: $($_.Exception.Message)"
  }
  try {
    $b = [System.Text.Encoding]::UTF8.GetBytes($out)
    $r.StatusCode = $code; $r.ContentType = 'application/json'; $r.ContentLength64 = $b.Length
    if ($b.Length) { $r.OutputStream.Write($b, 0, $b.Length) }
    $r.Close()
  } catch {}
}
