# Replacement media helper for the Still wallpaper: makes previous / play-pause / next work again.
# Not the original author's script. It listens on 127.0.0.1 only.
#   Install (starts now and at every sign-in):  powershell -ExecutionPolicy Bypass -File still-media.ps1 -Install
#   Remove:                                     powershell -ExecutionPolicy Bypass -File still-media.ps1 -Uninstall
param([switch]$Install, [switch]$Uninstall)
$ErrorActionPreference = 'Stop'
$PORT = 39017
$RUN = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run'

function Stop-Helper {
    Get-CimInstance Win32_Process -Filter "Name='powershell.exe'" |
        Where-Object { $_.ProcessId -ne $PID -and $_.CommandLine -like '*still-media.ps1*' -and $_.CommandLine -notlike '*-Install*' -and $_.CommandLine -notlike '*-Uninstall*' } |
        ForEach-Object { Stop-Process -Id $_.ProcessId -Force }
}

if ($Install -or $Uninstall) {
    $dir = Join-Path $env:LOCALAPPDATA 'StillMedia'
    Stop-Helper
    if ($Uninstall) {
        Remove-ItemProperty $RUN -Name StillMedia -ErrorAction SilentlyContinue
        Remove-Item $dir -Recurse -Force -ErrorAction SilentlyContinue
        Write-Host 'Removed.'
        return
    }
    New-Item -ItemType Directory -Force $dir | Out-Null
    $script = Join-Path $dir 'still-media.ps1'
    Copy-Item $PSCommandPath $script -Force
    $options = "--headless powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$script`""
    Set-ItemProperty $RUN -Name StillMedia -Value "conhost.exe $options"
    Start-Process conhost.exe -ArgumentList $options
    Write-Host 'Installed and running. The buttons appear in the music card within about 10 seconds.'
    return
}

Add-Type -Namespace Still -Name Keys -MemberDefinition '[DllImport("user32.dll")] public static extern void keybd_event(byte key, byte scan, uint flags, UIntPtr extra);'
$KEYS = @{ '/prev' = 0xB1; '/playpause' = 0xB3; '/next' = 0xB0 }

$server = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, $PORT)
$server.Start()
while ($true) {
    $client = $server.AcceptTcpClient()
    try {
        $client.ReceiveTimeout = 2000
        $stream = $client.GetStream()
        $buffer = New-Object byte[] 4096
        $n = 0
        $request = ''
        while ($n -lt $buffer.Length -and -not $request.Contains("`r`n`r`n")) {
            $read = $stream.Read($buffer, $n, $buffer.Length - $n)
            if ($read -le 0) { break }
            $n += $read
            $request = [Text.Encoding]::ASCII.GetString($buffer, 0, $n)
        }
        $method, $path = ($request -split "`r`n")[0] -split ' ' | Select-Object -First 2
        # Websites in your browser send their own Origin, so they're refused. The wallpaper sends none, "null" or "file://".
        $origin = if ($request -match '(?im)^Origin:\s*(\S+)') { $Matches[1] } else { '' }
        $local = $request -match "(?im)^Host:\s*127\.0\.0\.1:$PORT\s*$"
        $status = '403 Forbidden'
        $body = ''
        if ($local -and ($origin -eq '' -or $origin -eq 'null' -or $origin -like 'file:*')) {
            $status = '200 OK'
            if ($method -eq 'GET' -and $path -eq '/ping') {
                $body = 'still-media'
            } elseif ($method -eq 'POST' -and $KEYS.ContainsKey($path)) {
                try {
                    [Still.Keys]::keybd_event($KEYS[$path], 0, 1, [UIntPtr]::Zero)
                    [Still.Keys]::keybd_event($KEYS[$path], 0, 3, [UIntPtr]::Zero)
                } catch { $status = '500 Internal Server Error' }
            } elseif ($method -eq 'POST' -and $path -eq '/workshop') {
                Start-Process 'steam://url/CommunityFilePage/3829782620'
            } else {
                $status = '404 Not Found'
            }
        }
        $cors = if ($origin) { "Access-Control-Allow-Origin: $origin`r`n" } else { '' }
        $reply = [Text.Encoding]::ASCII.GetBytes("HTTP/1.1 $status`r`n${cors}Content-Type: text/plain`r`nContent-Length: $($body.Length)`r`nConnection: close`r`n`r`n$body")
        $stream.Write($reply, 0, $reply.Length)
    } catch {
        # A broken request only loses its own connection.
    } finally {
        $client.Close()
    }
}
