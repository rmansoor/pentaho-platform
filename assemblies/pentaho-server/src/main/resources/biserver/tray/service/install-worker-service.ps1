# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
#
# CWDI-392: runs the bundled Tray worker under an account of its own, as a Windows service, so a pipeline can't read
# the server's settings or Tray's tokens. Run once in an elevated PowerShell, with the server stopped:
#
#   tray\service\install-worker-service.ps1              set it up
#   tray\service\install-worker-service.ps1 -Refresh     after installing a connector plugin: let the worker read it
#   tray\service\install-worker-service.ps1 -Uninstall   back to the worker running as the server's account
#
# The service runs as the virtual account NT SERVICE\HelixTrayWorker (no password to manage). Its wrapper is Tomcat's
# procrun (tomcat\bin\tomcat10.exe, copied as helix-tray-worker.exe); a service stop runs "worker-stop", which asks the
# worker to let its running pipelines finish (worker.stop-wait-seconds). See docs\bundled-tray.md.
[CmdletBinding()]
param(
  [switch] $Uninstall,
  [switch] $Refresh,
  [string] $Java = "",
  [string] $Server = ""
)
$ErrorActionPreference = "Stop"

$ServiceName = "HelixTrayWorker"
$Account = "NT SERVICE\$ServiceName"
if (-not $Server) { $Server = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path }
$Settings = Join-Path $Server "tray\bundled.properties"
$Kit = Join-Path $Server "tray\worker-service"
$Wrapper = Join-Path $PSScriptRoot "helix-tray-worker.exe"
$LauncherJar = Join-Path $Server "tray\lib\helix-tray-launcher.jar"

function Die($Message) { Write-Error "install-worker-service: $Message"; exit 1 }

$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { Die "run it in an elevated PowerShell" }
if (-not (Test-Path $LauncherJar)) { Die "$Server has no bundled Tray (tray\lib\helix-tray-launcher.jar)" }

function Setting($Key, $Default) {
  if (Test-Path $Settings) {
    $line = Select-String -Path $Settings -Pattern "^\s*$([regex]::Escape($Key))\s*=\s*(\S+)" | Select-Object -Last 1
    if ($line) { return $line.Matches[0].Groups[1].Value }
  }
  return $Default
}

function Set-Account($Value) {
  $text = if (Test-Path $Settings) { Get-Content -Raw $Settings } else { "" }
  if ($text -match "(?m)^\s*worker\.account\s*=") {
    $text = $text -replace "(?m)^\s*worker\.account\s*=.*$", "worker.account=$Value"
  } else {
    $text += "`r`n# CWDI-392: server (the worker runs as this account) or separate (its own service and account)`r`nworker.account=$Value`r`n"
  }
  Set-Content -NoNewline -Encoding UTF8 -Path $Settings -Value $text
}

function Icacls { & icacls.exe @args | Out-Null; if ($LASTEXITCODE -ne 0) { Die "icacls $($args -join ' ') failed" } }

function Readable([string[]] $Paths) {
  foreach ($p in $Paths) {
    if (-not (Test-Path $p)) { continue }
    if ((Get-Item $p).PSIsContainer) { Icacls $p /grant "${Account}:(OI)(CI)RX" /T /C /Q }
    else { Icacls $p /grant "${Account}:RX" /C /Q }
  }
}

function Grant-Worker {
  $webInf = Join-Path $Server "tomcat\webapps\pentaho\WEB-INF"
  $system = Join-Path $Server "pentaho-solutions\system"
  Readable @((Join-Path $webInf "lib"), (Join-Path $webInf "classes"), (Join-Path $Server "tray\worker"),
    (Join-Path $system "pipelines\plugins"), $LauncherJar,
    (Join-Path $Server "plugin-manager\lib\helix-plugins.jar"))  # CWDI-636: the worker's plugin-sync command line
  Readable @(Get-ChildItem -Path (Join-Path $Server "tomcat\lib") -File -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -match '^(hsqldb|postgresql|mysql-connector).*\.jar$' } | ForEach-Object { $_.FullName })
  foreach ($plugin in Get-ChildItem -Path $system -Directory -ErrorAction SilentlyContinue) {
    $connectors = Join-Path $plugin.FullName "connectors"
    if (-not (Test-Path $connectors)) { continue }
    Readable @($connectors, (Join-Path $plugin.FullName ".helix-files.sha256"))
  }
}

function Set-Kit {
  $envDir = Join-Path $Kit "env"
  $stateDir = Join-Path $Kit "state"
  New-Item -ItemType Directory -Force -Path $envDir, $stateDir | Out-Null
  Icacls $Kit /grant "${Account}:RX" /C /Q
  # env: the launcher (the server's account) writes, the worker reads
  Icacls $envDir /grant "${Account}:(OI)(CI)RX" /T /C /Q
  # state: the worker's own
  Icacls $stateDir /grant "${Account}:(OI)(CI)M" /T /C /Q
}

function Listening($Port) {
  return [bool](Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue)
}

if ($Uninstall) {
  if (Get-Service -Name $ServiceName -ErrorAction SilentlyContinue) {
    Stop-Service -Name $ServiceName -ErrorAction SilentlyContinue
    & $Wrapper "//DS//$ServiceName" | Out-Null
  }
  Remove-Item -Force -ErrorAction SilentlyContinue $Wrapper
  & icacls.exe $Server /remove:g $Account /T /C /Q | Out-Null
  Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $Kit
  if (Test-Path $Settings) { Set-Account "server" }
  Write-Output "Removed the $ServiceName service; the worker runs as the server's account again at the next server start."
  Write-Output "The server folder stays closed to other accounts (the install removed their access; this doesn't restore it)."
  exit 0
}

if ($Refresh) {
  if (-not (Get-Service -Name $ServiceName -ErrorAction SilentlyContinue)) { Die "$ServiceName isn't installed; run the script without -Refresh first" }
  Grant-Worker
  Set-Kit
  Write-Output "The worker can read the connectors installed now. They load at its next look (worker.connector-rescan-seconds)."
  exit 0
}

if ((Listening (Setting "tray.port" 8099)) -or (Listening (Setting "worker.port" 8098))) {
  Die "the bundled Tray or worker is running; stop the server first (stop-pentaho.bat)"
}
if (-not $Java) {
  $cmd = Get-Command java.exe -ErrorAction SilentlyContinue
  if (-not $cmd) { Die "no java.exe on PATH; give -Java C:\path\to\bin\java.exe" }
  $Java = $cmd.Source
}
$Java = (Resolve-Path $Java).Path
$procrun = Join-Path $Server "tomcat\bin\tomcat10.exe"
if (-not (Test-Path $procrun)) { Die "$procrun is missing: the service wrapper comes from Tomcat" }

# The main protection: no account but the server's, Administrators, SYSTEM (and the worker, through the grants below)
# reads the server folder. Users, Authenticated Users and Everyone lose their access.
$owner = (Get-Acl $Server).Owner
Icacls $Server /grant "${owner}:(OI)(CI)F" /C /Q   # the server's account keeps its access, whatever group gave it
Icacls $Server /inheritance:d /C /Q
& icacls.exe $Server /remove:g "*S-1-5-32-545" "*S-1-5-11" "*S-1-1-0" /T /C /Q | Out-Null
Grant-Worker
$javaHome = Split-Path (Split-Path $Java)
if ($javaHome.StartsWith($Server, [StringComparison]::OrdinalIgnoreCase)) { Readable @($javaHome) }
Set-Kit
Set-Account "separate"

Copy-Item -Force $procrun $Wrapper
$stopWait = [int](Setting "worker.stop-wait-seconds" 60)
$logs = Join-Path $Kit "state\logs"
New-Item -ItemType Directory -Force -Path $logs | Out-Null
& $Wrapper "//IS//$ServiceName" --DisplayName "Helix bundled Tray worker" `
  --Description "The bundled Tray worker under its own account (CWDI-392)" --Startup auto `
  --StartMode exe --StartImage $Java --StartPath $Server --StartParams "-jar;$LauncherJar;worker;$Server" `
  --StopMode exe --StopImage $Java --StopPath $Server --StopParams "-jar;$LauncherJar;worker-stop;$Server" `
  --StopTimeout ($stopWait + 30) --LogPath $logs --LogPrefix "service"
if ($LASTEXITCODE -ne 0) { Die "the service couldn't be installed" }
& sc.exe config $ServiceName obj= $Account | Out-Null
if ($LASTEXITCODE -ne 0) { Die "the service couldn't be set to run as $Account" }
& sc.exe failure $ServiceName reset= 86400 actions= restart/10000/restart/60000/restart/300000 | Out-Null

Write-Output "Installed the $ServiceName service: the worker runs as $Account."
Write-Output "Start the server (start-pentaho.bat): it writes the worker's kit, then: Start-Service $ServiceName"
