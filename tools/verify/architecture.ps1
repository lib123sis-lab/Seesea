# Local Android architecture gate. No device installs or network downloads.
param([string]$Python = "python", [string]$GradleLib)
$ErrorActionPreference = "Stop"
function Invoke-ArchitectureCheck([string]$Command, [string[]]$Arguments) {
    & $Command @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Command failed with exit code $LASTEXITCODE" }
}
Push-Location (Join-Path $PSScriptRoot "../..")
$oldJava = $env:JAVA
$oldLib = $env:GRADLE_LIB
try {
    Invoke-ArchitectureCheck $Python @("-B", "tests/architecture/test_layer_direction.py")
    Invoke-ArchitectureCheck node @("tools/ci/check_conventions.mjs", "--line-budget-only")
    if ($GradleLib) {
        $env:GRADLE_LIB = (Resolve-Path -LiteralPath $GradleLib).Path
        $env:JAVA = (Resolve-Path (Join-Path $env:JAVA_HOME "bin/java.exe")).Path
        Invoke-ArchitectureCheck $Python @("-B", "tests/session/run_picker_host_tests.py")
        Invoke-ArchitectureCheck $Python @("-B", "tests/voice/run_pinyin_window_host_tests.py",
            "--gradle-lib", $env:GRADLE_LIB, "--java", $env:JAVA)
    }
    Invoke-ArchitectureCheck "./gradlew.bat" @(":lib:lexicon:test", ":app:testDebugUnitTest", ":app:assembleDebug",
        ":app:assembleDebugAndroidTest", ":macrobenchmark:compileBenchmarkReleaseKotlin", "--offline", "--console=plain")
} finally {
    $env:JAVA = $oldJava
    $env:GRADLE_LIB = $oldLib
    Pop-Location
}
