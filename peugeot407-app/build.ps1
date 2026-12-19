param([string[]]$LogFiles=@(), [switch]$KeepBuildDir)
$ErrorActionPreference = 'Stop'

$projectDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$rootDir = Split-Path -Parent $projectDir
$scratchTools = Join-Path $HOME '.gemini\antigravity\scratch\otojeta-407\tools'

# Resolve JDK 17+
$jdkHome = $null
if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) {
    $jdkHome = $env:JAVA_HOME
} elseif (Test-Path (Join-Path $scratchTools 'jdk17')) {
    $jdkDir = Get-ChildItem (Join-Path $scratchTools 'jdk17') -Directory | Select-Object -First 1
    if ($jdkDir) { $jdkHome = $jdkDir.FullName }
} else {
    $jc = Get-Command javac.exe -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($jc) { $jdkHome = Split-Path -Parent (Split-Path -Parent $jc.Source) }
}
if (-not $jdkHome -or -not (Test-Path (Join-Path $jdkHome 'bin\javac.exe'))) {
    throw 'Set JAVA_HOME to JDK 17+ (bin\javac.exe not found).'
}

# Resolve Android SDK
$sdkCandidates = @(
    $env:ANDROID_SDK_ROOT,
    $env:ANDROID_HOME,
    (Join-Path $env:LOCALAPPDATA 'Android\Sdk'),
    (Join-Path $scratchTools 'android-sdk')
)
$sdkRoot = $sdkCandidates | Where-Object { $_ -and (Test-Path (Join-Path $_ 'platforms\android-32\android.jar')) } | Select-Object -First 1
if (-not $sdkRoot) {
    throw 'Set ANDROID_SDK_ROOT to Android SDK with platforms\android-32 and build-tools\34.0.0+.'
}

$buildTools = Join-Path $sdkRoot 'build-tools\34.0.0'
if (-not (Test-Path $buildTools)) {
    $btDir = Get-ChildItem (Join-Path $sdkRoot 'build-tools') -Directory -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending | Select-Object -First 1
    if ($btDir) { $buildTools = $btDir.FullName }
}
$androidJar = Join-Path $sdkRoot 'platforms\android-32\android.jar'
if (-not (Test-Path $androidJar) -or -not (Test-Path (Join-Path $buildTools 'aapt2.exe'))) {
    throw "Android SDK incomplete under $sdkRoot (need platforms\android-32\android.jar and build-tools)."
}

$javac = Join-Path $jdkHome 'bin\javac.exe'
$java = Join-Path $jdkHome 'bin\java.exe'
$keytool = Join-Path $jdkHome 'bin\keytool.exe'
$aapt2 = Join-Path $buildTools 'aapt2.exe'
$d8 = Join-Path $buildTools 'd8.bat'
$zipalign = Join-Path $buildTools 'zipalign.exe'
$apksigner = Join-Path $buildTools 'apksigner.bat'

$env:JAVA_HOME = $jdkHome
$env:ANDROID_SDK_ROOT = $sdkRoot

$buildDir = Join-Path $rootDir ([guid]::NewGuid().ToString())
if (Test-Path $buildDir) { throw 'Build folder exists' }
$resFlatDir = Join-Path $buildDir 'res_flat'
$genDir = Join-Path $buildDir 'gen'
$classesDir = Join-Path $buildDir 'classes'
$dexDir = Join-Path $buildDir 'dex'
$testClassesDir = Join-Path $buildDir 'test_classes'
New-Item -ItemType Directory -Force -Path $resFlatDir, $genDir, $classesDir, $dexDir, $testClassesDir | Out-Null

try {
    Write-Host "=== 1. Compiling resources with aapt2 ==="
    $resDir = Join-Path $projectDir 'res'
    $resZip = Join-Path $buildDir 'res.zip'
    & $aapt2 compile --dir $resDir -o $resZip
    if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed: $LASTEXITCODE" }

    $baseApk = Join-Path $buildDir 'base.apk'
    $manifest = Join-Path $projectDir 'AndroidManifest.xml'
    & $aapt2 link -I $androidJar --manifest $manifest --java $genDir -o $baseApk $resZip
    if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed: $LASTEXITCODE" }

    Write-Host "=== 2. Compiling Java sources (--release 11) ==="
    $javaFiles = @()
    $javaFiles += (Get-ChildItem (Join-Path $projectDir 'src') -Recurse -Filter '*.java').FullName
    $javaFiles += (Get-ChildItem $genDir -Recurse -Filter '*.java').FullName
    & $javac --release 11 -encoding UTF-8 -cp $androidJar -d $classesDir $javaFiles
    if ($LASTEXITCODE -ne 0) { throw "javac failed: $LASTEXITCODE" }

    Write-Host "=== 3. Compiling and running JVM unit tests (SelfTest) ==="
    $testSrc = (Get-ChildItem (Join-Path $projectDir 'test') -Filter '*.java').FullName
    & $javac --release 11 -encoding UTF-8 -cp "$classesDir;$androidJar" -d $testClassesDir $testSrc
    if ($LASTEXITCODE -ne 0) { throw "SelfTest javac failed: $LASTEXITCODE" }

    & $java -cp "$testClassesDir;$classesDir;$androidJar" SelfTest @LogFiles
    if ($LASTEXITCODE -ne 0) { throw "SelfTest FAILED with exit code $LASTEXITCODE" }

    foreach($suite in @("JourneyTest","com.otojeta.peugeot407.ExtrasTest","com.otojeta.peugeot407.FuelTest","com.otojeta.peugeot407.AutoStatsTest","com.otojeta.peugeot407.CanStudyTest","com.otojeta.peugeot407.EngineEvidenceTest","com.otojeta.peugeot407.GpsPolicyTest","com.otojeta.peugeot407.PassiveSessionTest","com.otojeta.peugeot407.ShortDriveTest")){
        & $java -cp "$testClassesDir;$classesDir;$androidJar" $suite
        if($LASTEXITCODE){throw "$suite failed"}
    }
    & $java -cp "$testClassesDir;$classesDir;$androidJar" com.otojeta.peugeot407.ClimatePanelTest @LogFiles
    if($LASTEXITCODE){throw 'ClimatePanelTest failed'}
    & $java -cp "$testClassesDir;$classesDir;$androidJar" com.otojeta.peugeot407.DirectTest @LogFiles
    if($LASTEXITCODE){throw 'DirectTest failed'}
    & $java -cp "$testClassesDir;$classesDir;$androidJar" com.otojeta.peugeot407.OptionalCanLogTest
    if($LASTEXITCODE){throw 'OptionalCanLogTest failed'}
    & $java -cp "$testClassesDir;$classesDir;$androidJar" com.otojeta.peugeot407.CanInputsTest @LogFiles
    if($LASTEXITCODE){throw 'CanInputsTest failed'}
    & $java -cp "$testClassesDir;$classesDir;$androidJar" com.otojeta.peugeot407.DieselTest
    if ($LASTEXITCODE -ne 0) { throw "DieselTest failed" }
    & $java -cp "$testClassesDir;$classesDir;$androidJar" com.otojeta.peugeot407.AutoHudTest
    if ($LASTEXITCODE -ne 0) { throw "AutoHudTest failed" }
    & $java -cp "$testClassesDir;$classesDir;$androidJar" com.otojeta.peugeot407.FeatherMotionTest
    if($LASTEXITCODE){throw 'FeatherMotionTest failed'}
    & $java -cp "$testClassesDir;$classesDir;$androidJar" com.otojeta.peugeot407.MonitorTest @LogFiles
    if($LASTEXITCODE){throw 'MonitorTest failed'}
    & $java -cp "$testClassesDir;$classesDir;$androidJar" com.otojeta.peugeot407.PassiveTest @LogFiles
    if($LASTEXITCODE){throw 'PassiveTest failed'}
    & $java -cp "$testClassesDir;$classesDir;$androidJar" LongDrive "$projectDir\test\fixture112.json"
    if($LASTEXITCODE){throw 'Migration or long drive failed'}

    Write-Host "=== 4. Converting bytecode to DEX with d8 ==="
    $classFiles = Join-Path $buildDir 'classes.jar'
    & (Join-Path $jdkHome 'bin\jar.exe') cf $classFiles -C $classesDir .
    if ($LASTEXITCODE) { throw 'jar failed' }
    & $d8 --min-api 26 --lib $androidJar --output $dexDir $classFiles
    if ($LASTEXITCODE -ne 0) { throw "d8 failed: $LASTEXITCODE" }

    Write-Host "=== 5. Packaging classes.dex into APK ==="
    $unalignedApk = Join-Path $buildDir 'unaligned.apk'
    Copy-Item $baseApk $unalignedApk -Force
    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::Open($unalignedApk, [System.IO.Compression.ZipArchiveMode]::Update)
    try {
        $dexFile = Join-Path $dexDir 'classes.dex'
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $dexFile, 'classes.dex', [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    } finally {
        $zip.Dispose()
    }

    Write-Host "=== 6. Aligning APK with zipalign -p 4 ==="
    $alignedApk = Join-Path $buildDir 'aligned.apk'
    & $zipalign -p -f 4 $unalignedApk $alignedApk
    if ($LASTEXITCODE -ne 0) { throw "zipalign failed: $LASTEXITCODE" }

    Write-Host "=== 7. Signing APK (v2 + v3) ==="
    $signingDir = Join-Path $env:LOCALAPPDATA 'Peugeot407Signing'
    $keystore = if ($env:P407_KEYSTORE_PATH) { $env:P407_KEYSTORE_PATH } else { Join-Path $signingDir 'peugeot407-release.jks' }
    $passFile = if ($env:P407_KEYSTORE_PASS_FILE) { $env:P407_KEYSTORE_PASS_FILE } else { Join-Path $signingDir 'keystore.pass' }
    $keyAlias = 'peugeot407'
    $signedApk = Join-Path $buildDir 'Peugeot407-Companion.apk'

    if ((Test-Path $passFile) -and (Test-Path $keystore)) {
        $env:P407_SIGN_PASS = (Get-Content -Raw $passFile).Trim()
    } else {
        Write-Warning "No external release keystore found; signed with temporary debug key."
        $keystore = Join-Path $buildDir 'debug.jks'
        $keyAlias = 'debug'
        $env:P407_SIGN_PASS = 'android'
        & $keytool -genkeypair -keystore $keystore -storepass android -keypass android `
            -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Eject Debug,O=Android,C=US" | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "keytool debug key generation failed: $LASTEXITCODE" }
    }

    try {
        & $apksigner sign --ks $keystore --ks-pass "env:P407_SIGN_PASS" --key-pass "env:P407_SIGN_PASS" `
            --ks-key-alias $keyAlias --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true `
            --out $signedApk $alignedApk
        if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed: $LASTEXITCODE" }
    } finally {
        Remove-Item Env:P407_SIGN_PASS -ErrorAction SilentlyContinue
    }

    Write-Host "=== 8. Copying to usb_package and verifying ==="
    $usbDir = Join-Path $rootDir 'usb_package'
    New-Item -ItemType Directory -Force -Path $usbDir | Out-Null
    $finalApk = Join-Path $usbDir 'Peugeot407-Companion.apk'
    Copy-Item $signedApk $finalApk -Force

    & $apksigner verify --verbose --print-certs $finalApk
    if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed: $LASTEXITCODE" }

    Write-Host "=== Checking final APK alignment ==="
    & $zipalign -c -v 4 $finalApk
    if ($LASTEXITCODE -ne 0) { throw "zipalign check failed: $LASTEXITCODE" }

    Write-Host "=== aapt2 dump badging ==="
    & $aapt2 dump badging $finalApk
    if ($LASTEXITCODE -ne 0) { throw "aapt2 dump badging failed: $LASTEXITCODE" }

    Write-Host "=== aapt2 dump permissions ==="
    & $aapt2 dump permissions $finalApk
    if ($LASTEXITCODE -ne 0) { throw "aapt2 dump permissions failed: $LASTEXITCODE" }

    $item = Get-Item $finalApk
    $hash = (Get-FileHash $finalApk -Algorithm SHA256).Hash
    Write-Host "========================================"
    Write-Host "FINAL APK: $($item.FullName)"
    Write-Host "SIZE:      $($item.Length) bytes"
    Write-Host "SHA-256:   $hash"
    Write-Host "========================================"
} finally {
    if (-not $KeepBuildDir -and (Test-Path $buildDir)) {
        Remove-Item $buildDir -Recurse -Force -ErrorAction SilentlyContinue
    }
}
