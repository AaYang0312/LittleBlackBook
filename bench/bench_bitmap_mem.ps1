# 对比 Redis Set 与 Bitmap 在不同点赞量级下的 MEMORY USAGE（真实 Redis 7 实例）
# 用户 ID 分布在 [1, MaxUID]（对应 10 万和 100 万用户规模）
$ErrorActionPreference = "Stop"

function Test-Scale([int]$MaxUID, [int[]]$LikesList) {
    Write-Host "=== MaxUID=$MaxUID ==="
    foreach ($n in $LikesList) {
        $step = [math]::Max(1, [math]::Floor($MaxUID / $n))
        # 用 Redis Lua 在服务端生成 Set 与 Bitmap，避免几十万次 docker exec
        $luaSet = "redis.call('DEL','bench:set'); for i=1,$n do redis.call('SADD','bench:set', i*$step) end; return redis.call('MEMORY','USAGE','bench:set')"
        $luaBm  = "redis.call('DEL','bench:bm');  for i=1,$n do redis.call('SETBIT','bench:bm', i*$step, 1) end; return redis.call('MEMORY','USAGE','bench:bm')"
        # redis-cli -x eval 或直接传参
        $setBytes = [int64](docker exec deployments-redis-1 redis-cli eval "redis.call('DEL','bench:set'); for i=1,$n do redis.call('SADD','bench:set', i*$step) end; return redis.call('MEMORY','USAGE','bench:set')" 0)
        $bmBytes  = [int64](docker exec deployments-redis-1 redis-cli eval "redis.call('DEL','bench:bm');  for i=1,$n do redis.call('SETBIT','bench:bm', i*$step, 1) end; return redis.call('MEMORY','USAGE','bench:bm')" 0)
        $savePct = [math]::Round((1.0 - ($bmBytes / [double]$setBytes)) * 100, 2)
        Write-Host ("  likes={0,-7} Set={1,-10} bytes  Bitmap={2,-10} bytes  saved={3}%" -f $n, $setBytes, $bmBytes, $savePct)
    }
    docker exec deployments-redis-1 redis-cli DEL bench:set bench:bm *> $null
}

Test-Scale 100000 @(1000, 10000, 50000, 100000)
Test-Scale 1000000 @(1000, 10000, 100000, 500000)
