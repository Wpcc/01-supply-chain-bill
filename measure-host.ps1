#requires -Version 7.0
# Read-only Windows baseline for a local test run. Do not collect process command lines or credentials.
param(
    [ValidateRange(3,3600)][int]$Samples=15,
    [ValidateRange(1,60)][int]$IntervalSeconds=1,
    [string]$Jdk=$env:JDK17_HOME
)
$ErrorActionPreference='Stop'
if (!$Jdk) {
    $Jdk=if(Test-Path 'D:\soft\Java\jdk-17.0.3.1\bin\javac.exe'){'D:\soft\Java\jdk-17.0.3.1'}else{$env:JAVA_HOME}
}
if (!$Jdk -or !(Test-Path "$Jdk/bin/javac.exe")) { throw 'Specify the project JDK with -Jdk' }
$out=Join-Path $PSScriptRoot "logs/host-$(Get-Date -Format 'yyyyMMdd-HHmmss-fff')"
$tempDir=Join-Path $PSScriptRoot 'work/build-tmp'
$homeDir=Join-Path $PSScriptRoot 'work/java-home'
foreach($path in $out,$tempDir,$homeDir){[IO.Directory]::CreateDirectory($path) | Out-Null}

$oldTemp,$oldTmp=$env:TEMP,$env:TMP
try {
    $env:TEMP=$env:TMP=$tempDir
    $lines=& "$Jdk/bin/java.exe" "-Djava.io.tmpdir=$tempDir" "-Duser.home=$homeDir" '-Xlog:gc+init=info' '-XX:+PrintFlagsFinal' -version 2>&1
    if ($LASTEXITCODE -or !($lines -match 'version "17\.')) { throw 'Project JDK 17 probe failed' }
    $flags=[ordered]@{}
    foreach($line in $lines) {
        if ("$line" -match 'version "([^"]+)"') { $flags.Version=$Matches[1] }
        if ("$line" -match 'CPUs: \d+ total, (\d+) available') { $flags.VisibleCPUs=[int]$Matches[1] }
        if ("$line" -match '\s(InitialHeapSize|MaxHeapSize)\s+=\s+(\d+)') {
            $flags[$Matches[1]+'MiB']=[math]::Round([long]$Matches[2]/1MB,2)
        }
        if ("$line" -match '\sUse((?:G1|Serial|Parallel|Z|Shenandoah|Epsilon)GC)\s+=\s+true') { $flags.GC=$Matches[1] }
        if ("$line" -match '\s(ParallelGCThreads|ConcGCThreads|CICompilerCount)\s+=\s+(\d+)') {
            $flags[$Matches[1]]=[int]$Matches[2]
        }
    }
} finally { $env:TEMP=$oldTemp; $env:TMP=$oldTmp }

$cpu=@(Get-CimInstance Win32_Processor)
$os=Get-CimInstance Win32_OperatingSystem
$ram=Get-CimInstance Win32_PhysicalMemory | Measure-Object Capacity -Sum
$pages=@(Get-CimInstance Win32_PageFileUsage | Select-Object Name,AllocatedBaseSize,CurrentUsage,PeakUsage)
$disk=@(Get-PSDrive -PSProvider FileSystem | Where-Object Name -in 'C','D' |
    Select-Object Name,@{N='FreeGiB';E={[math]::Round($_.Free/1GB,2)}})
$processes=@(Get-Process -Name java,javaw,mysqld,redis-server -ErrorAction SilentlyContinue |
    Select-Object Id,ProcessName,@{N='WorkingSetMiB';E={[math]::Round($_.WorkingSet64/1MB,1)}},
        @{N='PrivateMiB';E={[math]::Round($_.PrivateMemorySize64/1MB,1)}},@{N='Threads';E={$_.Threads.Count}})
$hostInfo=[ordered]@{
    OS=$os.Caption; CpuModel=($cpu.Name -join ', '); PhysicalCores=($cpu|Measure-Object NumberOfCores -Sum).Sum
    LogicalCPUs=($cpu|Measure-Object NumberOfLogicalProcessors -Sum).Sum
    InstalledMiB=$ram.Sum/1MB; VisibleMiB=[math]::Round($os.TotalVisibleMemorySize/1024)
    PageFiles=$pages; Disks=$disk; Processes=$processes; Jdk=$Jdk; Probe=$flags
}
$hostInfo | ConvertTo-Json -Depth 5 | Set-Content "$out/host.json" -Encoding utf8
Write-Host "Baseline: $out"
$csv="$out/samples.csv"
for($i=0;$i -lt $Samples;$i++){
    if($i){Start-Sleep -Seconds $IntervalSeconds}
    $usage=Get-CimInstance Win32_PerfFormattedData_PerfOS_Processor -Filter "Name='_Total'"
    $memory=Get-CimInstance Win32_PerfFormattedData_PerfOS_Memory
    if(!$usage -or !$memory.CommitLimit){throw 'Windows performance counters unavailable'}
    [pscustomobject]@{
        Time=(Get-Date -Format o)
        CpuPct=$usage.PercentProcessorTime
        AvailableMiB=$memory.AvailableMBytes
        CommitPct=[math]::Round(100*$memory.CommittedBytes/$memory.CommitLimit,1)
        CommitLimitMiB=[math]::Round($memory.CommitLimit/1MB)
        CommitFreeMiB=[math]::Round(($memory.CommitLimit-$memory.CommittedBytes)/1MB)
        PagesInPerSec=$memory.PagesInputPersec
    } | Export-Csv $csv -Append -Encoding utf8
}
$rows=Import-Csv $csv
$stats=foreach($key in 'CpuPct','AvailableMiB','CommitPct','CommitLimitMiB','CommitFreeMiB','PagesInPerSec'){
    $m=$rows | ForEach-Object {[double]$_.$key} | Measure-Object -Average -Minimum -Maximum
    [pscustomobject]@{Metric=$key;Min=$m.Minimum;Mean=[math]::Round($m.Average,1);Max=$m.Maximum}
}
$stats | Export-Csv "$out/summary.csv" -Encoding utf8
$flags | ConvertTo-Json
$stats | Format-Table
