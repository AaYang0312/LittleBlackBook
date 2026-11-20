param([string]$Label = "run", [double]$Ratio = 0.05, [int]$Total = 2000)
# 混合流量分发吞吐：发布 Total 条笔记（大 V 占 Ratio），计时到 feed_fanout 队列清空，
# 吞吐 = Total / 耗时（单位：笔记/秒，含发布耗时，所以是下限）。
$ErrorActionPreference = "Continue"
function Q { ((docker exec deployments-rabbitmq-1 rabbitmqctl list_queues name messages 2>$null) | Select-String "^feed_fanout\s").Line -replace '.*\s', '' }
docker exec deployments-rabbitmq-1 rabbitmqctl purge_queue feed_fanout *> $null
Start-Sleep 2
$t0 = Get-Date
$out = .\bin\bench.exe -scenario publish -mix-bigv-ratio $Ratio -total $Total -c 20 2>&1
$pub = ($out | Select-String "PUBLISHED").Line
while ($true) { $q = Q; if ($q -eq "0") { break }; Start-Sleep -Milliseconds 200; if (((Get-Date) - $t0).TotalSeconds -gt 300) { "TIMEOUT queue=$q"; break } }
$el = ((Get-Date) - $t0).TotalSeconds
$rate = $Total / $el
"[$Label ratio=$Ratio] $pub  drain_total=$([math]::Round($el,2))s  => $([math]::Round($rate,1)) notes/s"
Add-Content docs/benchmark/fanout.log "$(Get-Date -Format s) [$Label ratio=$Ratio total=$Total] notes_per_s=$([math]::Round($rate,1)) drain_s=$([math]::Round($el,2)) $pub"
docker exec deployments-mysql-1 mysql -uroot -proot123 -e "delete from xhs.notes where title='bench'" *> $null
