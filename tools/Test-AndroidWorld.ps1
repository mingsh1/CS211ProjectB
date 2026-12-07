param([string]$DeviceSerial = '')
$ErrorActionPreference = 'Stop'
$repository = Split-Path $PSScriptRoot -Parent
$classes = Join-Path $repository 'android/workload/build/host-tests'
New-Item -ItemType Directory -Path $classes -Force | Out-Null
& javac -d $classes (Join-Path $repository 'android/workload/src/main/java/edu/cs211/androidworld/WorkloadSpec.java') (Join-Path $repository 'tests/androidworld/WorkloadSpecTest.java')
if ($LASTEXITCODE -ne 0) { throw 'Host test compilation failed.' }
& java -cp $classes WorkloadSpecTest
if ($LASTEXITCODE -ne 0) { throw 'Host fixture/evaluator tests failed.' }
& (Join-Path $repository 'android/gradlew.bat') -p (Join-Path $repository 'android') :workload:assembleDebug :workload:assembleDebugAndroidTest :workload:lintDebug :app:assembleDebug --console=plain
if ($LASTEXITCODE -ne 0) { throw 'Android build or lint failed.' }
if ($DeviceSerial) {
    & adb -s $DeviceSerial install -r -t (Join-Path $repository 'android/workload/build/outputs/apk/debug/workload-debug.apk')
    if ($LASTEXITCODE -ne 0) { throw 'Runner installation failed.' }
    & adb -s $DeviceSerial install -r -t (Join-Path $repository 'android/workload/build/outputs/apk/androidTest/debug/workload-debug-androidTest.apk')
    if ($LASTEXITCODE -ne 0) { throw 'Device test installation failed.' }
    $deviceResult = & adb -s $DeviceSerial shell am instrument -w edu.cs211.androidworld.test/edu.cs211.androidworld.SmokeInstrumentation
    $deviceResult | Write-Output
    if ($LASTEXITCODE -ne 0 -or -not ($deviceResult -match '^PASS:')) { throw 'Device instrumentation did not pass.' }
    Write-Output 'If OPPO marked the service interrupted, re-enable AndroidWorld task control before a live workload.'
}
