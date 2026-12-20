# Run from an elevated PowerShell only if Windows blocks access from the same Wi-Fi.
# Scope the temporary rule to this Java process's executable, address and port.
$ErrorActionPreference = 'Stop'
$listener = Get-NetTCPConnection -State Listen -LocalPort 18100
if (@($listener).Count -ne 1) { throw 'Expected one CampusTrade listener.' }
$app = Get-Process -Id $listener.OwningProcess
$cmd = (Get-CimInstance Win32_Process -Filter "ProcessId=$($app.Id)").CommandLine
if ($app.Name -ne 'java' -or $cmd -notlike '*campus-trade.jar*--trade.invited=true*') {
    throw 'Start the invited edition first.'
}
$wifi = Get-NetIPAddress -IPAddress $listener.LocalAddress
$name = "CampusTrade-Invite-$($app.Id)"
try {
    New-NetFirewallRule -Name $name -DisplayName $name -Direction Inbound -Action Allow `
        -Program $app.Path -InterfaceAlias $wifi.InterfaceAlias -LocalAddress $listener.LocalAddress `
        -RemoteAddress LocalSubnet -Protocol TCP -LocalPort 18100 -PolicyStore ActiveStore | Out-Null
    Write-Output 'CampusTrade LAN rule enabled until the share process exits.'
    $app.WaitForExit(28800000) | Out-Null
} finally {
    Remove-NetFirewallRule -Name $name -PolicyStore ActiveStore -ErrorAction SilentlyContinue
}
