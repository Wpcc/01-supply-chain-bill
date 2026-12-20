# Project-local MySQL 8 instance. Never load machine-wide my.ini.
$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
try {
    $exe=(Get-Command mysqld.exe).Source
    $base=Split-Path (Split-Path $exe)
    $dir=Join-Path $PSScriptRoot '.mysql-demo'
    $argsDb=@('--no-defaults',"--basedir=$base","--datadir=$dir/data",'--bind-address=127.0.0.1','--port=13306','--mysqlx=OFF',"--log-error=$dir/mysql.log")
    if (!(Test-Path $dir)) {
        New-Item -ItemType Directory $dir | Out-Null
        & $exe @argsDb --initialize
        if ($LASTEXITCODE) { throw 'Initialization failed. Check .mysql-demo/mysql.log' }
        $pass=[guid]::NewGuid().ToString('N')+'Z!4'
        $admin=[guid]::NewGuid().ToString('N')+'Z!4'
        $sql=@(
            "ALTER USER 'root'@'localhost' IDENTIFIED BY '$admin';"
            'CREATE DATABASE draft_store CHARACTER SET utf8mb4;'
            'USE draft_store;'
            foreach($name in 'schema','data') {
                (Get-Content "draft-store/src/main/resources/$name.sql" -Raw).Trim() -replace '\s+', ' '
            }
            "CREATE USER 'draft_reader'@'localhost' IDENTIFIED BY '$pass';"
            "GRANT SELECT ON draft_store.bill_inventory TO 'draft_reader'@'localhost';"
        )
        $sql | Set-Content "$dir/init.sql" -Encoding ascii
        $pass | Set-Content "$dir/reader" -Encoding ascii
        $admin | Set-Content "$dir/admin" -Encoding ascii
    }
    if (Test-Path "$dir/init.sql") {
        if (Test-Path "$dir/bootstrap-started") { throw 'Inspect .mysql-demo/mysql.log before restarting.' }
        Rename-Item -LiteralPath "$dir/init.sql" -NewName bootstrap-started
        $argsDb+="--init-file=$dir/bootstrap-started"
    }
    Write-Host 'Local MySQL on 127.0.0.1:13306. Wait for ready for connections in .mysql-demo/mysql.log'
    & $exe @argsDb
    if ($LASTEXITCODE) {throw 'See .mysql-demo/mysql.log'}
} finally { Pop-Location }
