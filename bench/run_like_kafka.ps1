$ErrorActionPreference = "Continue"
function Metric($name) {
    $line = ((Invoke-WebRequest -UseBasicParsing http://localhost:9101/metrics).Content -split "`n" | Select-String $name | Select-Object -First 1).Line
    if (-not $line) { return 0 }
    [double]($line -replace '.* ', '')
}
function SqlStats {
    docker exec deployments-mysql-1 mysql -uroot -proot123 -N -e "show global status where Variable_name in ('Com_insert','Com_update','Innodb_row_lock_waits','Innodb_row_lock_time')" 2>$null
}

Start-Sleep 3
$beforeConsumed = Metric 'xbs_mq_consume_total\{queue="like_event",result="ok"\}'
"--- MySQL before ---"; SqlStats

$t0 = Get-Date
$out = .\bin\bench.exe -scenario like-burst -c 200 -users 5000 -out docs/benchmark/results-p3.jsonl 2>&1
$out
$noteId = ($out | Select-String "note_id=(\d+)").Matches[0].Groups[1].Value

while ($true) {
    $nowConsumed = (Metric 'xbs_mq_consume_total\{queue="like_event",result="ok"\}') - $beforeConsumed
    if ($nowConsumed -ge 5000) { break }
    if (((Get-Date) - $t0).TotalSeconds -gt 60) { "TIMEOUT consumed=$nowConsumed"; break }
    Start-Sleep -Milliseconds 100
}
$drainSec = ((Get-Date) - $t0).TotalSeconds
"drain_total = $([math]::Round($drainSec, 3))s  (throughput = $([math]::Round(5000 / $drainSec, 1)) events/s)"
"--- MySQL after ---"; SqlStats
docker exec deployments-mysql-1 mysql -uroot -proot123 -N -e "SELECT count(*), (SELECT like_count FROM xhs.notes WHERE id=$noteId) FROM xhs.likes WHERE note_id=$noteId" 2>$null
