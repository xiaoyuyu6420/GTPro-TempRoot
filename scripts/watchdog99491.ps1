param([switch]$Once, [switch]$Direct)

# HONOR GT Pro (PPG-AN00) 11.0.0.125 auto-root watcher.
#
# Default (B pipeline):
#   1. wait for the phone to finish booting AND user 0 to be unlocked
#   2. start the Shizuku server as shell if it is not running
#   3. launch com.gtpro.rootshell, which auto-runs the CVE-2026-99491 exploit
#      through Shizuku and restores SELinux/kptr afterwards
#   4. verify kernelsu; if the app path did not produce root in time, fall back
#      to the direct adb runner /data/local/tmp/root99491.sh
#
# -Direct skips Shizuku and always runs the adb runner (works while locked).
#
# The app shows a one-time notice on its first launch. Accept it once; until then
# the Shizuku pipeline below times out and the watcher falls back to the adb runner.

$ErrorActionPreference = 'SilentlyContinue'
$script:created = $false
$script:mutex = New-Object System.Threading.Mutex($true, 'Local\GTProRootWatcherB', [ref]$script:created)
if (-not $script:created) { exit }

$log = Join-Path $PSScriptRoot 'watchdog99491.log'
$app = 'com.gtpro.rootshell'
$activity = 'com.gtpro.rootshell/.MainActivity'
$shizukuPkg = 'moe.shizuku.privileged.api'
$rootScript = '/data/local/tmp/root99491.sh'

function Log([string]$m) {
    $line = "{0} {1}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $m
    Write-Host $line
    Add-Content -Path $log -Value $line -Encoding UTF8
}

function Get-AdbDevice {
    $out = & adb devices 2>$null
    foreach ($line in $out) {
        if ($line -match '^\s*(\S+)\s+device\s*$') { return $Matches[1] }
    }
    return $null
}

function Sh([string]$serial, [string]$cmd) {
    return ((& adb -s $serial shell $cmd 2>$null) -join "`n").Trim()
}

function Is-Booted([string]$serial) {
    return (Sh $serial 'getprop sys.boot_completed') -eq '1'
}

function Is-Unlocked([string]$serial) {
    $state = Sh $serial "dumpsys user | grep -m1 'State:'"
    return $state -match 'RUNNING_UNLOCKED'
}

function Is-Ksu([string]$serial) {
    $n = Sh $serial "grep -c '^kernelsu ' /proc/modules"
    return $n -match '^[1-9]'
}

function Start-Shizuku([string]$serial) {
    $ps = Sh $serial 'ps -A | grep shizuku_server'
    if ($ps) { return $true }
    $path = Sh $serial "pm path $shizukuPkg"
    if ($path -notmatch 'package:(.+)/base\.apk') {
        Log "cannot resolve ${shizukuPkg} path: $path"
        return $false
    }
    $lib = $Matches[1] + '/lib/arm64/libshizuku.so'
    Log "starting Shizuku: $lib"
    $out = Sh $serial $lib
    foreach ($l in ($out -split "`n")) { if ($l) { Log "  $l" } }
    Start-Sleep -Seconds 2
    return [bool](Sh $serial 'ps -A | grep shizuku_server')
}

function Run-Direct([string]$serial) {
    Log "direct adb runner: $rootScript"
    $t0 = Get-Date
    $out = & adb -s $serial shell "sh $rootScript" 2>&1
    foreach ($l in $out) { Add-Content -Path $log -Value $l -Encoding UTF8 }
    Log ("direct runner finished in {0:n1}s" -f ((Get-Date) - $t0).TotalSeconds)
    return (Is-Ksu $serial)
}

function Verify-Root([string]$serial) {
    $id = Sh $serial "printf 'id\nexit\n' | /data/local/tmp/ksud_patched debug su"
    if ($id -match 'uid=0') { Log "ROOT OK: $id" } else { Log "ROOT CHECK: $id" }
    return ($id -match 'uid=0')
}

Log ("watcher start (host=$env:COMPUTERNAME, direct=$Direct)")
$lockedLoops = 0
while ($true) {
    $serial = Get-AdbDevice
    if (-not $serial) {
        if ($Once) { Log 'no adb device'; break }
        Start-Sleep -Seconds 10
        continue
    }
    if (-not (Is-Booted $serial)) {
        if ($Once) { Log "$serial not booted"; break }
        Start-Sleep -Seconds 10
        continue
    }
    if (Is-Ksu $serial) {
        Log "$serial booted, kernelsu already loaded"
        $lockedLoops = 0
        if ($Once) { break }
        Start-Sleep -Seconds 30
        continue
    }

    $ok = $false
    if (-not $Direct -and (Is-Unlocked $serial)) {
        Log "$serial unlocked, kernelsu missing -> Shizuku pipeline"
        if (Start-Shizuku $serial) {
            Log "launching $activity"
            [void](Sh $serial "am start -n $activity")
            for ($i = 0; $i -lt 60; $i++) {
                Start-Sleep -Seconds 4
                if (Is-Ksu $serial) { $ok = $true; break }
            }
            if ($ok) { Log 'Shizuku pipeline: kernelsu loaded' }
            else { Log 'Shizuku pipeline timed out' }
        } else {
            Log 'Shizuku start failed'
        }
    } elseif (-not $Direct) {
        $lockedLoops++
        if ($lockedLoops -ge 12) {
            Log "$serial locked for ~3min; running direct adb fallback"
            [void](Run-Direct $serial)
            [void](Verify-Root $serial)
            $lockedLoops = 0
            if ($Once) { break }
            Start-Sleep -Seconds 30
            continue
        }
        Log "$serial locked; waiting for unlock before Shizuku pipeline"
        if ($Once) { break }
        Start-Sleep -Seconds 15
        continue
    }

    if (-not $ok) { [void](Run-Direct $serial) }
    [void](Verify-Root $serial)
    if ($Once) { break }
    Start-Sleep -Seconds 30
}
Log 'watcher stop'
