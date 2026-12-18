# Local, reproducible entry point for folders containing spaces or an ampersand.
$ErrorActionPreference = 'Stop'
Push-Location -LiteralPath $PSScriptRoot
try {
    $localBuild = 'S:\Android\YomiBuild'
    if (Test-Path -LiteralPath "$localBuild\jdk-21.0.13.1+2\bin\java.exe") {
        $env:JAVA_HOME = "$localBuild\jdk-21.0.13.1+2"
        $env:GRADLE_USER_HOME = "$localBuild\gradle"
        $env:ANDROID_HOME = 'S:\Android\Sdk'
        $env:TEMP = 'S:\Android\temp'
        $env:TMP = $env:TEMP
    }
    & "$env:JAVA_HOME\bin\java.exe" -jar .\gradle\wrapper\gradle-wrapper.jar :app:assembleRelease --max-workers=3 --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Yomi build failed.' }
    Get-ChildItem -LiteralPath '.\app\build\outputs\apk\release' -Filter '*.apk'
} finally {
    Pop-Location
}
