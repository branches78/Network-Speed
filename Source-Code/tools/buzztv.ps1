# Busca la BuzzTV en la red local (su IP cambia) y, si se pasa un APK, lo instala en ella.
#
#   .\tools\buzztv.ps1                                  # solo muestra la dirección de la TV
#   .\tools\buzztv.ps1 -Apk "..\Releases\Debug Releases\NetworkSpeed-1.1.0-debug.apk"
#
# 1) Mira los dispositivos que adb ya tiene conectados.
# 2) Si no está, revisa toda la red (/24) buscando el puerto 5555 (depuración ADB por red), se conecta
#    a cada equipo que lo tenga abierto y se queda con el que diga ser de la marca BuzzTV.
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
    # 1) Ya conectada.
    $connected = & $Adb devices | Select-String "^(\S+:$Port)\s+device$" | ForEach-Object { $_.Matches[0].Groups[1].Value }
    foreach ($serial in $connected) {
        if ((Get-Brand $serial) -eq $Brand) { return $serial }
    }

    # 2) Recorre las redes locales (Ethernet / Wi-Fi) con prefijo /24.
    $nets = Get-NetIPAddress -AddressFamily IPv4 |
        Where-Object { $_.PrefixLength -eq 24 -and $_.IPAddress -notlike '169.254.*' -and $_.IPAddress -notlike '127.*' } |
        ForEach-Object { ($_.IPAddress -split '\.')[0..2] -join '.' } | Select-Object -Unique
    foreach ($net in $nets) {
        Write-Host "Buscando en $net.0/24..."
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
    Write-Error "No se encontró la $Brand. Revisa que esté encendida, en la misma red y con la depuración ADB por red activa."
    exit 1
}
Write-Host "$Brand en $tv"

if ($Apk) {
    & $Adb -s $tv install -r $Apk
    exit $LASTEXITCODE
}
