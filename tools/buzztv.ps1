# Finds the BuzzTV on the local network (its IP changes) and, if an APK is given, installs it there.
#
#   .\tools\buzztv.ps1                                  # only shows the TV's address
#   .\tools\buzztv.ps1 -Apk "..\Releases\Debug Releases\NetworkSpeed-1.1.0-debug.apk"
#
# 1) Checks the devices adb already has connected.
# 2) If it isn't there, scans the whole network (/24) for port 5555 (ADB over network), connects
#    to every host that has it open and keeps the one that reports being a BuzzTV.
param(
    [string]$Apk,
    [string]$Adb = "D:/Aplicaciones/AndroidSDK/platform-tools/adb.exe",
    [string]$Brand = "BuzzTV",
    [int]$Port = 5555,
    [int]$TimeoutMs = 300
)

function Get-Brand([string]$serial) {
    (& $Adb -s $serial shell getprop ro.product.brand 2>$null | Out-String).Trim()
}

function Find-Tv {
    # 1) Already connected.
    $connected = & $Adb devices | Select-String "^(\S+:$Port)\s+device$" | ForEach-Object { $_.Matches[0].Groups[1].Value }
    foreach ($serial in $connected) {
        if ((Get-Brand $serial) -eq $Brand) { return $serial }
    }

    # 2) Scan the local networks (Ethernet / Wi-Fi) with a /24 prefix.
    $nets = Get-NetIPAddress -AddressFamily IPv4 |
        Where-Object { $_.PrefixLength -eq 24 -and $_.IPAddress -notlike '169.254.*' -and $_.IPAddress -notlike '127.*' } |
        ForEach-Object { ($_.IPAddress -split '\.')[0..2] -join '.' } | Select-Object -Unique
    foreach ($net in $nets) {
        Write-Host "Scanning $net.0/24..."
        $probes = 1..254 | ForEach-Object {
            $client = New-Object System.Net.Sockets.TcpClient
            [pscustomobject]@{ Ip = "$net.$_"; Client = $client; Task = $client.ConnectAsync("$net.$_", $Port) }
        }
        Start-Sleep -Milliseconds $TimeoutMs
        $open = $probes | Where-Object { $_.Task.Status -eq 'RanToCompletion' } | ForEach-Object { $_.Ip }
        $probes | ForEach-Object { $_.Client.Dispose() }
        foreach ($ip in $open) {
            $serial = "${ip}:$Port"
            & $Adb connect $serial | Out-Null
            if ((Get-Brand $serial) -eq $Brand) { return $serial }
        }
    }
    return $null
}

$tv = Find-Tv
if (-not $tv) {
    Write-Error "$Brand not found. Check that it is on, on the same network and with ADB network debugging enabled."
    exit 1
}
Write-Host "$Brand at $tv"

if ($Apk) {
    & $Adb -s $tv install -r $Apk
    exit $LASTEXITCODE
}
