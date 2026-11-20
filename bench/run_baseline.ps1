$ErrorActionPreference = "Continue"
$out = "docs/benchmark/results.jsonl"
Remove-Item $out -ErrorAction SilentlyContinue
$b = ".\bin\bench.exe"
function Metric($name) { ((Invoke-WebRequest -UseBasicParsing http://localhost:9101/metrics).Content -split "`n" | Select-String "^$name" | Select-Object -First 1).Line -replace '.* ', '' }
function Queue($q) { (docker exec deployments-rabbitmq-1 rabbitmqctl list_queues name messages 2>$null | Select-String "^$q\s" ).Line -replace '.*\s', '' }

& $b -scenario following -c 200 -d 20s -users 2000 -out $out
& $b -scenario detail -c 200 -d 20s -out $out
& $b -scenario notfound -c 200 -d 20s -out $out

# 点赞洪峰：5000 用户点赞同一笔记；记录 MySQL 行锁等待与积压消化时间
function Lock { docker exec deployments-mysql-1 mysql -uroot -proot123 -N -e "show global status where Variable_name in ('Innodb_row_lock_waits','Innodb_row_lock_time')" 2>$null }
"--- row lock before"; Lock
$t0 = Get-Date
& $b -scenario like-burst -c 200 -users 5000 -out $out
$sent = (Get-Date)
while ([int](Queue "like_event") -gt 0) { Start-Sleep -Milliseconds 500 }
"like_event drain time after burst start: $(((Get-Date) - $t0).TotalSeconds) s (burst send took $(($sent-$t0).TotalSeconds) s)"
"--- row lock after"; Lock

# 大 V 发帖 -> 分发速率
$w0 = [double](Metric "xbs_feed_fanout_writes_total"); $s0 = Get-Date
& $b -scenario publish -author 1 -c 5 -d 10s -out $out
Start-Sleep 30
$w1 = [double](Metric "xbs_feed_fanout_writes_total")
"fanout inbox writes/s (publish+30s) = $(($w1 - $w0) / ((Get-Date) - $s0).TotalSeconds)"
"queue feed_fanout remaining: $(Queue 'feed_fanout')"
