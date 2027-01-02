# 从 ag-ui 执行，先完成 mvn test-compile。只使用新建、绑定回环的临时实例。
$ErrorActionPreference='Stop'
$env:JAVA_TOOL_OPTIONS='-XX:ActiveProcessorCount=2 -XX:TieredStopAtLevel=1 -Xmx512m'
if ((Resolve-Path "$PSScriptRoot/../..").Path -ne (Get-Location).Path) { throw '请从 ag-ui 运行' }
$runId=[guid]::NewGuid().ToString('N')
$base=(New-Item -ItemType Directory -Path ("target/p6mysql-"+$runId)).FullName
$clientArgs=@('--no-defaults','--protocol=tcp','-h127.0.0.1','-P13389','-uroot','--default-character-set=utf8mb4')
$server=(Get-Command mysqld.exe).Source
function Invoke-FixtureSql([string]$statement) {
    & mysql.exe @clientArgs -N -B --database=openui_acceptance "--execute=$statement"
    if ($LASTEXITCODE) { throw '隔离 SQL 校验失败' }
}
function Invoke-FixtureTest([string]$phase,[string]$suite) {
    & mvn -o "-Dp6.phase=$phase" "-Dp6.id=$runId" "-Dp1.mysql=true" "-Dtest=$suite" surefire:test *> "$base/$phase.log"
    if ($LASTEXITCODE) { throw "$phase 验证失败，详见 $base/$phase.log" }
}
foreach($name in 'seed','restore') {
    if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains 13389) { throw '验收端口已使用' }
    $data=(New-Item -ItemType Directory -Path "$base/$name").FullName
    $cfg=@('--no-defaults',"--datadir=$data",'--bind-address=127.0.0.1','--port=13389','--mysqlx=OFF','--skip-log-bin','--secure-file-priv=NULL')
    & $server @cfg --initialize-insecure "--log-error=$base/init-$name.log"
    if ($LASTEXITCODE) { throw '初始化失败' }
    $instance=Start-Process -FilePath $server -ArgumentList ($cfg+@("--log-error=$base/mysql-$name.log")) -PassThru -WindowStyle Hidden
    $owned=$false
    try {
        for($i=0;$i -lt 90 -and !$instance.HasExited;$i++){
            Start-Sleep -Seconds 1
            $dir=& mysql.exe @clientArgs -N -B '--execute=SELECT @@datadir' 2>$null
            if ($LASTEXITCODE -eq 0 -and $dir) {
                $owned=([IO.Path]::GetFullPath($dir).TrimEnd('\') -eq $data)
                break
            }
        }
        if (!$owned) { throw '无法核实隔离实例归属' }
        & mysql.exe @clientArgs '--execute=CREATE DATABASE openui_acceptance CHARACTER SET utf8mb4 COLLATE utf8mb4_bin'
        if ($LASTEXITCODE) { throw '无法创建空库' }
        if ($name -eq 'seed') {
            foreach($v in 3,27,4,20,21,30,31,32,33,34) {
                $sql=@(Get-ChildItem "src/main/resources/db/mysql/V${v}__*.sql")
                if ($sql.Count -ne 1) {throw "基线版本不明确 V$v"}
                Invoke-FixtureSql ("source "+$sql[0].FullName.Replace('\','/'))
            }
            Invoke-FixtureTest seed ProtocolRecoveryTest
            $baseline=Invoke-FixtureSql "SELECT COUNT(*),SUM(deadline_at-requested_at),MIN(delivery_state) FROM chat_approval_decision"
            if ($baseline -ne "1`t180000`tready") {throw '审批原始期限或状态不符'}
            & mysqldump.exe @clientArgs --single-transaction --no-tablespaces --set-gtid-purged=OFF "--result-file=$base/backup.sql" openui_acceptance
            if ($LASTEXITCODE) {throw '备份失败'}
            Copy-Item -LiteralPath "$base/seed-workspace" -Destination "$base/journal" -Recurse
        } else {
            Invoke-FixtureSql ("source "+$base.Replace('\','/')+"/backup.sql")
            Copy-Item -LiteralPath "$base/journal" -Destination "$base/restore-workspace" -Recurse
            if ((Invoke-FixtureSql 'SELECT COUNT(*) FROM rm_head') -lt 1) {throw '缺少展示检查点'}
            # 仅对新建还原库中的可重建展示缓存操作，保留用户目录、审批、输入、卡片和日志。
            foreach($table in 'rm_block','rm_content','rm_change','rm_item','rm_pending','rm_raw','rm_head','display_view','display_turn','display_message','display_head') {
                Invoke-FixtureSql "DELETE FROM $table"
            }
            Invoke-FixtureTest restore ProtocolRecoveryTest
            Invoke-FixtureTest race 'BusinessCardTest#originalCardAndRace,InputQueueTest#acceptedOnlyRestartAndClaimRace'
            Invoke-FixtureTest operations ApprovalOperationsTest
            if ((Invoke-FixtureSql "SELECT COUNT(*) FROM chat_approval_operation WHERE deadline_at-created_at<>300000 OR (execution_state IN ('running','ready','succeeded','unknown') AND decision<>'approved')") -ne 0) { throw '独立操作期限或授权错误' }
            $indexes=Invoke-FixtureSql "SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.statistics WHERE table_schema=DATABASE() AND index_name IN ('idx_chat_input_head','idx_chat_input_recovery','idx_approval_deadline','idx_approval_turn','uq_chat_input_card')"
            if ($indexes -ne 5) {throw '缺少索引'}
            if ((Invoke-FixtureSql "SELECT COUNT(*) FROM chat_input i LEFT JOIN chat_business_card c ON i.session_pk=c.session_pk AND i.card_id=c.card_id WHERE i.card_id IS NOT NULL AND c.card_id IS NULL") -ne 0) {throw '存在孤立答复'}
            Invoke-FixtureSql 'SELECT VERSION(); SELECT delivery_state,COUNT(*) FROM chat_approval_decision GROUP BY delivery_state; SELECT state,COUNT(*) FROM chat_input GROUP BY state'
        }
    } finally {
        if ($owned -and !$instance.HasExited) {
            & mysqladmin.exe @clientArgs shutdown
            if (!$instance.WaitForExit(60000)) {throw '隔离实例尚未关闭'}
        }
    }
}
Write-Output "通过，临时证据 $base"
