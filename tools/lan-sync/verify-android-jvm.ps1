param(
    [Parameter(Mandatory = $true)][ValidatePattern('^emulator-[0-9]+$')][string]$Serial,
    [Parameter(Mandatory = $true)][string]$Apk,
    [string]$Java = 'java.exe',
    [string]$Keytool = 'keytool.exe'
)
$ErrorActionPreference = 'Stop'
$readyTag = 'KototoroLanFixture'
$devicePort = 41257
$run = [Guid]::NewGuid().ToString('N').Substring(0, 16)
$dir = New-Item -ItemType Directory -Path (Join-Path ([IO.Path]::GetTempPath()) "kototoro-lan-$run")
$p12 = Join-Path $dir.FullName 'fixture.p12'
$out = Join-Path $dir.FullName 'instrumentation.log'
$err = Join-Path $dir.FullName 'instrumentation-errors.log'
$fixture = Join-Path $PSScriptRoot 'JvmTlsFixture.java'
$localPort = $null
$instrument = $null
try {
    adb -s $Serial install -r -t $Apk
    if ($LASTEXITCODE -ne 0) { throw 'Failed to install the test APK' }
    & $Keytool -genkeypair -alias peer -keyalg EC -groupname secp256r1 -dname 'CN=Kototoro interop fixture' -validity 1 -storetype PKCS12 -keystore $p12 -storepass testfixture
    if ($LASTEXITCODE -ne 0) { throw 'Failed to generate fixture certificate' }
    $hostPin = (& $Java $fixture pin $p12 | Select-Object -Last 1)
    if ($LASTEXITCODE -ne 0 -or $hostPin -notmatch '^[a-f0-9]{64}$') { throw 'Could not export fixture certificate pin' }
    $assignedPort = (adb -s $Serial forward tcp:0 "tcp:$devicePort" | Select-Object -Last 1)
    if ($LASTEXITCODE -ne 0 -or $assignedPort -notmatch '^[0-9]+$') { throw 'Failed to create loopback-only ADB forwarding' }
    $localPort = $assignedPort
    $arguments = @(
        '-s', $Serial, 'shell', 'am', 'instrument', '-w',
        '-e', 'class', 'org.skepsun.kototoro.core.library.AndroidLanTrustTest#exchangeWithExternalJvmPeer',
        '-e', 'lanFixturePin', $hostPin, '-e', 'lanFixturePort', "$devicePort",
        '-e', 'lanFixtureRun', $run,
        'org.skepsun.kototoro.core.library.test/androidx.test.runner.AndroidJUnitRunner'
    )
    $adb = (Get-Command adb).Source
    $instrument = Start-Process -FilePath $adb -ArgumentList $arguments -WindowStyle Hidden -RedirectStandardOutput $out -RedirectStandardError $err -PassThru
    $androidPin = $null
    for ($i = 0; $i -lt 36; $i++) {
        $matching = (adb -s $Serial logcat -d -t 2000 -s "${readyTag}:I" "*:S") |
            Select-String -Pattern "READY $run ([a-f0-9]{64})"
        if ($matching) {
            $androidPin = $matching[0].Matches[0].Groups[1].Value
            break
        }
        if ($instrument.HasExited) { break }
        Start-Sleep -Milliseconds 400
    }
    if (!$androidPin) { throw 'Android fixture did not publish its test pin' }
    & $Java $fixture $p12 $androidPin $localPort progress
    if ($LASTEXITCODE -ne 0) { throw 'JVM fixture exchange failed' }
    if (!$instrument.WaitForExit(10000)) { throw 'Android instrumentation did not finish' }
    $result = Get-Content -LiteralPath $out -Raw
    if ($result -notmatch 'OK \(1 test\)') { throw 'Android fixture did not pass' }
    $result
} catch {
    if (Test-Path -LiteralPath $out) { Get-Content -LiteralPath $out }
    if (Test-Path -LiteralPath $err) { Get-Content -LiteralPath $err }
    throw
} finally {
    if ($null -ne $localPort) { adb -s $Serial forward --remove "tcp:$localPort" }
    if ($instrument -and !$instrument.HasExited) {
        adb -s $Serial shell am force-stop org.skepsun.kototoro.core.library.test
        Stop-Process -InputObject $instrument -ErrorAction SilentlyContinue
    }
    foreach ($file in @($p12, $out, $err)) {
        if (Test-Path -LiteralPath $file) { Remove-Item -LiteralPath $file }
    }
    Remove-Item -LiteralPath $dir.FullName
}
