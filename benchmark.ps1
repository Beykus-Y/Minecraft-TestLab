param(
    [ValidateSet('Quick','Standard','Custom')] [string]$Profile='Quick',
    [string]$Config='benchmark.json',
    [string]$Gradle='',
    [switch]$Plan
)
$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
try {
    if (!$env:JAVA_HOME -or !(Test-Path "$env:JAVA_HOME\bin\javac.exe")) {
        $jdk = Get-Command java.exe -All | Where-Object Source -Match 'jdk-25' | Select-Object -First 1
        if (!$jdk) { throw 'Set JAVA_HOME to JDK 25' }
        $env:JAVA_HOME = Split-Path (Split-Path $jdk.Source)
    }
    if (!$Gradle) {
        $Gradle=(Get-Command gradle.bat -ErrorAction SilentlyContinue).Source
        if (!$Gradle) {
            $Gradle=(Get-ChildItem "$HOME\.gradle\wrapper\dists\gradle-9.8*-bin\*\*\bin\gradle.bat" | Select-Object -First 1).FullName
        }
    }
    if (!$Gradle) { throw 'Specify -Gradle path to Gradle 9.8.x gradle.bat' }
    $env:LAB_GPU=(Get-CimInstance Win32_VideoController | Where-Object Name -Match 'RX 5600 XT' | ForEach-Object {"$($_.Name) $($_.DriverVersion)"})
    $env:LAB_RAM=(Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory
    $env:LAB_CPU=(Get-CimInstance Win32_Processor).Name
    python tools/hardware.py $Profile $Config $Gradle $Plan.IsPresent
    if ($LASTEXITCODE) {throw 'Inspect benchmark report and logs'}
} finally { Pop-Location }
