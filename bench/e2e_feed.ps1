$ErrorActionPreference = "Stop"
$BASE = "http://localhost:8080/api/v1"
function J($m, $p, $t, $b) {
  $h = @{}; if ($t) { $h.Authorization = "Bearer $t" }
  $sw = [Diagnostics.Stopwatch]::StartNew()
  if ($b) { $r = Invoke-RestMethod -Method $m -Uri "$BASE$p" -Headers $h -ContentType application/json -Body ($b | ConvertTo-Json) -TimeoutSec 20 }
  else { $r = Invoke-RestMethod -Method $m -Uri "$BASE$p" -Headers $h -TimeoutSec 20 }
  Write-Host ("  {0} {1} {2}ms" -f $m, $p, $sw.ElapsedMilliseconds)
  $r
}
$s = Get-Random -Maximum 99999
foreach ($n in "alice$s", "bob$s") { $null = J POST /users/register $null @{username = $n; password = "123456" } }
$at = (J POST /users/login $null @{username = "alice$s"; password = "123456" }).data.token
$bt = (J POST /users/login $null @{username = "bob$s"; password = "123456" }).data.token
$aid = (J GET /users/me $at $null).data.id
$bid = (J GET /users/me $bt $null).data.id
$null = J POST "/users/$aid/follow" $bt $null
$null = J POST "/users/1/follow" $bt $null
$n1 = (J POST /notes $at @{title = "e2e-push"; content = "x"; images = @("http://x/1.jpg") } $null).data.id
$u1t = (J POST /users/login $null @{username = "u1"; password = "123456" }).data.token
$n2 = (J POST /notes $u1t @{title = "e2e-pull"; content = "x"; images = @("http://x/2.jpg") } $null).data.id
Start-Sleep 3
$f = J GET "/feed/following?size=20" $bt $null
$ids = @($f.data.list | ForEach-Object { "$($_.id)" })
"push note in feed: $($ids -contains "$n1") | pull(bigV) note in feed: $($ids -contains "$n2") | feed size: $($ids.Count)"
"bob inbox score of push note: [$(docker exec deployments-redis-1 redis-cli zscore feed:inbox:$bid $n1)]"
"bob inbox score of pull note: [$(docker exec deployments-redis-1 redis-cli zscore feed:inbox:$bid $n2)] (empty = not pushed, as designed)"
"u1 outbox score of pull note: [$(docker exec deployments-redis-1 redis-cli zscore feed:outbox:1 $n2)]"
docker exec deployments-mysql-1 mysql -uroot -proot123 -e "delete from xhs.notes where title in ('e2e-push','e2e-pull')" *> $null

