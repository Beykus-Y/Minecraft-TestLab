param([string]$File)
$ErrorActionPreference='SilentlyContinue'
$lhm=Get-CimInstance -Namespace root/LibreHardwareMonitor -ClassName Sensor
while (!(Test-Path "$File.stop")) {
    $gpu=Get-CimInstance Win32_PerfFormattedData_GPUPerformanceCounters_GPUEngine | Where-Object Name -Match 'engtype_3D$'
    $clients=@(Get-Process java | Where-Object MainWindowTitle -Like '*Minecraft*' | Select-Object -ExpandProperty Id)
    $other=$gpu | Where-Object { $_.Name -match '^pid_(\d+)_' -and [int]$Matches[1] -notin $clients }
    $mem=Get-CimInstance Win32_PerfFormattedData_GPUPerformanceCounters_GPUAdapterMemory
    $cpu=Get-CimInstance Win32_PerfFormattedData_PerfOS_Processor -Filter "Name='_Total'"
    $ram=Get-CimInstance Win32_PerfFormattedData_PerfOS_Memory
    if($lhm){$lhm=Get-CimInstance -Namespace root/LibreHardwareMonitor -ClassName Sensor}
    $row=[ordered]@{
        ms=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        other_3d=if($clients.Count -eq 1 -and $gpu){($other | Measure-Object UtilizationPercentage -Sum).Sum}
        cpu=$cpu.PercentProcessorTime
        available_mb=$ram.AvailableMBytes
        gpu_3d=if($gpu){($gpu | Measure-Object UtilizationPercentage -Sum).Sum}
        vram_bytes=if($mem){($mem | Measure-Object DedicatedUsage -Sum).Sum}
    }
    foreach($s in $lhm){
        if($s.Identifier -match '^/(gpu-amd|amdcpu)/0/(temperature|clock|power)/' ){
            $row[$s.Identifier+' '+$s.Name]=$s.Value
        }
    }
    [pscustomobject]$row | ConvertTo-Json -Compress | Add-Content -Encoding ascii $File
    Start-Sleep -Milliseconds 1000
}
