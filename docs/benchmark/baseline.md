# 基线压测（baseline-v1）

> 在任何优化之前，用**当前代码**跑出的基线。后续每个阶段都用同一套数据 + 同一台机器 + 同一组命令复测。

## 环境（跑之前填写）

| 项 | 值 |
|---|---|
| CPU / 内存 | |
| OS / Docker | |
| MySQL / Redis / RabbitMQ 版本 | mysql:8.0 / redis:7 / rabbitmq:3.13 |
| server / worker 实例数 | 1 / 1 |
| 数据规模 | `make seed`：users=100000 notes=100000 bigv=5 bigv-fans=50000 avg-follow=30 |

## 复现步骤

```bash
make up                 # 起 MySQL/Redis/RabbitMQ/MinIO
make run-server         # :8080，指标/pprof :9100
make run-worker         # 指标/pprof :9101
make seed               # 造数据（约几分钟）
# 先预热 inbox：对若干作者发帖，等 worker 分发完，再测翻页
make bench-publish-bigv # 大 V 发帖
make bench-following
make bench-detail
make bench-notfound
make bench-like
```

结果追加到 `docs/benchmark/results.jsonl`；worker 分发吞吐从 `http://localhost:9101/metrics` 读取
`xbs_feed_fanout_writes_total`、`xbs_feed_fanout_duration_seconds`。

## 指标定义

| 指标 | 口径 |
|---|---|
| Feed 分发吞吐 | worker 每秒完成分发的笔记数（`rate(xbs_feed_fanout_duration_seconds_count[1m])`），同时记录 `rate(xbs_feed_fanout_writes_total)` 的 Redis 写入次数 |
| 翻页耗时 | following 场景 page-1/10/25 的 P99 |
| 点赞洪峰 | like-burst 期间 MySQL `Innodb_row_lock_waits` / `Innodb_row_lock_time` 增量，以及 worker 积压消化时间 |
| 穿透防护 | notfound 场景下 MySQL QPS（`Com_select` 增量） |

## 结果

| 场景 | 并发 | QPS | P50 | P95 | P99 | 错误 | 备注 |
|---|---|---|---|---|---|---|---|
| following page-1 | 200 | | | | | | |
| following page-10 | 200 | | | | | | |
| following page-25 | 200 | | | | | | |
| detail-hot | 200 | | | | | | |
| notfound | 200 | | | | | | |
| like-burst | 200 | | | | | | |
| 大 V 发帖 → 分发吞吐 | 20 | | | | | | 粉丝 50000 |
