param([string]$Label = "run")
# 分发吞吐：清空队列 → 大 V 发帖 10s → 再等 20s → 以 inbox 写入计数除以总时长。结束后清理积压。
$ErrorActionPreference = "Continue"
function Metric($name) { ((Invoke-WebRequest -UseBasicParsing http://localhost:9101/metrics).Content -split "`n" | Select-String "^$name" | Select-Object -First 1).Line -replace '.* ', '' }
docker exec deployments-rabbitmq-1 rabbitmqctl purge_queue feed_fanout *> $null
Start-Sleep 2
$w0 = [double](Metric "xbs_feed_fanout_writes_total"); $t0 = Get-Date
.\bin\bench.exe -scenario publish -author 1 -c 5 -d 10s
Start-Sleep 20
$w1 = [double](Metric "xbs_feed_fanout_writes_total"); $el = ((Get-Date) - $t0).TotalSeconds
$rate = ($w1 - $w0) / $el
"[$Label] fanout inbox writes/s = $([math]::Round($rate))  (writes=$($w1-$w0), elapsed=$([math]::Round($el))s)"
Add-Content docs/benchmark/fanout.log "$(Get-Date -Format s) [$Label] writes_per_s=$([math]::Round($rate))"
docker exec deployments-rabbitmq-1 rabbitmqctl purge_queue feed_fanout *> $null
docker exec deployments-mysql-1 mysql -uroot -proot123 -e "delete from xhs.notes where title='bench'" *> $null
