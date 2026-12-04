param([Parameter(Mandatory=$true)][string]$Adb, [string]$Serial)
$ErrorActionPreference = 'Stop'
$adbExe = (Resolve-Path -LiteralPath $Adb).Path
$package = 'com.cse489.smartlandmarks'
if ([string]::IsNullOrWhiteSpace($Serial)) {
    $lines = & $adbExe devices
    if ($LASTEXITCODE -ne 0) { throw 'Could not list Android devices.' }
    $devices = @($lines | ForEach-Object { if ($_ -match '^([^\s]+)\s+device\s*$') { $Matches[1] } })
    if ($devices.Count -ne 1) { throw 'Connect exactly one authorized emulator/device or specify -Serial.' }
    $Serial = $devices[0]
}
& $adbExe -s $Serial shell run-as $package id | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'Install the debug APK first. Provisioning requires authorized ADB and a debuggable app.' }
& $adbExe -s $Serial shell am force-stop $package
if ($LASTEXITCODE -ne 0) { throw 'Could not stop app.' }
$secret = Read-Host 'Enter your assigned API credential (hidden)' -AsSecureString
$ptr = [IntPtr]::Zero
$plain = $null
try {
    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
    $plain = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr).Trim()
    if ($plain.Length -lt 1 -or $plain.Length -gt 512 -or $plain -notmatch '^[!-~]+$') { throw 'Invalid credential format. Use the assigned code without spaces.' }
    # The value is passed only via stdin, never as an ADB argument or as a local file.
    # App-private staging file is consumed on refresh and excluded from backups.
    $command = "run-as $package sh -c 'umask 077; mkdir -p no_backup && cat > no_backup/access.pending.tmp && test -s no_backup/access.pending.tmp && mv -f no_backup/access.pending.tmp no_backup/access.pending'"
    $plain | & $adbExe -s $Serial shell -T $command
    if ($LASTEXITCODE -ne 0) { throw 'Credential transfer failed.' }
} finally {
    if ($ptr -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr) }
    if ($null -ne $secret) { $secret.Dispose() }
    Remove-Variable plain,secret,ptr -ErrorAction SilentlyContinue
    & $adbExe -s $Serial shell run-as $package rm -f no_backup/access.pending.tmp | Out-Null
}
& $adbExe -s $Serial shell am start -n "$package/.MainActivity"
if ($LASTEXITCODE -ne 0) { throw 'Could not launch app. Start it manually.' }
Write-Host 'Deployment configuration transferred. Check the app for live landmarks. Transfer does not prove API authentication.'
