param(
  [ValidateSet('build','store','business','check','workflow','command','doc','limit','thirdparty','shcpe','mock','workflow-check')]
  [string]$Task='build',
  [string]$Jdk=$env:JDK17_HOME,
  [switch]$Offline, [switch]$Nacos, [switch]$MySQL, [switch]$Redis
)
$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
$previousEnv=@{}
foreach ($name in 'JAVA_HOME','JAVA_TOOL_OPTIONS','TEMP','TMP') {
  $previousEnv[$name]=[Environment]::GetEnvironmentVariable($name,'Process')
}
$loadedKeys = @()
try {
  # Scope cache and scratch files to this checkout, including forked test JVMs.
  $javaHomeDir=Join-Path $PSScriptRoot 'work/java-home'
  $repo=Join-Path $javaHomeDir '.m2/repository'
  $tempDir=Join-Path $PSScriptRoot 'work/build-tmp'
  foreach ($dir in $repo,$tempDir) { [IO.Directory]::CreateDirectory($dir) | Out-Null }
  $env:TEMP=$tempDir
  $env:TMP=$tempDir
  $env:JAVA_TOOL_OPTIONS=($env:JAVA_TOOL_OPTIONS + ' "-Djava.io.tmpdir=' + $tempDir + '" "-Duser.home=' + $javaHomeDir + '"').Trim()
  if (!$Jdk) {
    $Jdk=if(Test-Path 'D:\soft\Java\jdk-17.0.3.1\bin\javac.exe') {'D:\soft\Java\jdk-17.0.3.1'} else {$env:JAVA_HOME}
  }
  if (!$Jdk -or !(Test-Path "$Jdk/bin/javac.exe") -or (& "$Jdk/bin/javac.exe" -version) -notmatch '^javac 17\.') {
    throw 'Provide a JDK 17 directory via -Jdk or JDK17_HOME'
  }
  $env:JAVA_HOME=$Jdk
  $mavenArgs=@('-gs','local-settings.xml',"-Dmaven.repo.local=$repo",'-ntp')
  if ($Task -eq 'build') {
    $options=$mavenArgs
    if ($Offline) {$options+='-o'}
    & mvn.cmd @options package
  } elseif ($Task -eq 'check') {
    Add-Type -AssemblyName System.Net.Http
    $port=if($env:SERVER_PORT){[int]$env:SERVER_PORT}else{8081}
    $client=[System.Net.Http.HttpClient]::new()
    try {
      foreach($case in @('DEMO001 200 AVAILABLE','DEMO002 200 LOCKED','DEMO999 404 NOT_FOUND','bad 400 INVALID_TICKET','DEMO001 200 LOCKED bob','DEMO003 404 NOT_FOUND alice','DEMO003 200 AVAILABLE bob','DEMO004 404 NOT_FOUND alice','DEMO004 200 AVAILABLE carol','DEMO001 404 NOT_FOUND carol','DEMO001 403 UNKNOWN_USER invalid')) {
        $ticket,$code,$expected,$user=$case.Split(' ')
        $client.DefaultRequestHeaders.Clear()
        if ($user) {$client.DefaultRequestHeaders.Add("X-Demo-User",$user)}
        $response=$client.GetAsync("http://127.0.0.1:$port/api/tickets/$ticket").Result
        $body=$response.Content.ReadAsStringAsync().Result | ConvertFrom-Json
        if ([int]$response.StatusCode -ne [int]$code -or $body.status -ne $expected -or !$body.traceId) {throw "Failed: $case"}
        if ($code -notin '400','403') {
          foreach ($service in 'business','store') {
            if (!(Select-String -Quiet -SimpleMatch $body.traceId "logs/draft-$service.log")) {throw "Missing trace in $service"}
          }
        }
        Write-Output "PASS $case $($body.traceId)"
      }
    } finally {$client.Dispose()}
    return
  } else {
    # The mock is HTTP-only. The exchange adapter is stateless.
    $Nacos = $Task -notin 'workflow-check','mock'
    $MySQL = $Task -ne 'shcpe'
    if ($Task -eq "store") { $MySQL = $true; $Redis = $true }
    $profileArgs = @()
    if ($Redis -and $Task -ne "store") { throw "Use -Redis only on store" }
    if ($Nacos -or $MySQL -or $Redis) {
      $allowed = @()
      if ($Redis) { $allowed += "REDIS_HOST","REDIS_PORT","REDIS_PASSWORD","REDIS_DATABASE" }
      if ($Nacos) { $allowed += "NACOS_SERVER_ADDR","NACOS_USERNAME","NACOS_PASSWORD" }
      if ($MySQL) { $allowed += "MYSQL_HOST","MYSQL_PORT","MYSQL_USERNAME","MYSQL_PASSWORD" }
      if (Test-Path -LiteralPath .env -PathType Leaf) {
        foreach ($line in Get-Content -LiteralPath .env -Encoding UTF8) {
          if ($line -match '^\s*(#|$)') { continue }
          if ($line -notmatch '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') {
            throw 'Invalid .env entry. Use KEY=value, one per line.'
          }
          $key = $Matches[1]
          $value = $Matches[2].Trim()
          if ($key -notin $allowed) { continue }
          if (Test-Path -LiteralPath "Env:$key") { continue }
          if ($value.Length -ge 2 -and $value[0] -in '"',"'" -and $value[-1] -eq $value[0]) {
            $value = $value.Substring(1, $value.Length - 2)
          }
          if ($value.Length) {
            [Environment]::SetEnvironmentVariable($key, $value, 'Process')
            $loadedKeys += $key
          }
        }
      }
    }
    if ($Task -eq "workflow-check") {
      if (!$env:MYSQL_USERNAME -or !$env:MYSQL_PASSWORD) {throw "Configure MYSQL_USERNAME and MYSQL_PASSWORD in .env"}
      $opts=$mavenArgs+@("-pl","draft-workflow","-Dtest=TrustMySqlIT")
      if ($Offline) { $opts+="-o" }
      & mvn.cmd @opts test
      if ($LASTEXITCODE) { throw "Workflow verification failed" }
      return
    }
    $profiles=@()
    if ($Redis) { $profiles += "redis" }
    if ($Nacos) {
      if (!$env:NACOS_USERNAME -or !$env:NACOS_PASSWORD) {
        throw 'Set NACOS_USERNAME and NACOS_PASSWORD in .env or the environment. See .env.example.'
      }
      $profiles += "nacos"
    }
    if ($MySQL) {
      if (!$env:MYSQL_USERNAME -or !$env:MYSQL_PASSWORD) {throw "Configure MYSQL_USERNAME and MYSQL_PASSWORD in .env"}
      $profiles += "mysql"
    }
    if ($profiles.Count) { $profileArgs += "--spring.profiles.active=" + ($profiles -join ",") }
    if ($Task -in 'mock','shcpe' -and !$env:DEMO_RECEIPT_TOKEN) {
      # One shared local credential. Never pass it on the Java command line.
      $file=Join-Path $PSScriptRoot '.env.receipt'
      if (!(Test-Path -LiteralPath $file)) {
        $value=[guid]::NewGuid().ToString('N')+[guid]::NewGuid().ToString('N')
        try { New-Item -Path $file -ItemType File -Value $value -ErrorAction Stop | Out-Null }
        catch { if (!(Test-Path -LiteralPath $file)) { throw } }
      }
      $env:DEMO_RECEIPT_TOKEN=[IO.File]::ReadAllText($file).Trim()
      $loadedKeys+='DEMO_RECEIPT_TOKEN'
    }
    if ($Task -eq 'shcpe') {
      $receiptPort=if($env:RECEIPT_PORT){[int]$env:RECEIPT_PORT}else{18091}
      $profileArgs += "--server.port=$receiptPort"
    }
    if ($Task -eq 'mock') {
      # A business SERVER_PORT in the same terminal must not override the mock listener.
      $mockPort=if($env:MOCK_PORT){[int]$env:MOCK_PORT}else{18090}
      $profileArgs += "--server.port=$mockPort"
    }
    & "$Jdk/bin/java.exe" -jar "draft-$Task/target/draft-$Task-0.4.0.jar" @profileArgs
  }
  if ($LASTEXITCODE) {throw "$Task failed ($LASTEXITCODE)"}
} finally {
  foreach ($key in $loadedKeys) { Remove-Item -LiteralPath "Env:$key" -ErrorAction SilentlyContinue }
  foreach ($name in $previousEnv.Keys) {
    [Environment]::SetEnvironmentVariable($name,$previousEnv[$name],'Process')
  }
  Pop-Location
}

