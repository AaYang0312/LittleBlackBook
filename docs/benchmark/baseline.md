# 基线压测（baseline-v1）

> 在任何优化之前，用**当前代码**跑出的基线。后续每个阶段都用同一套数据 + 同一台机器 + 同一组命令复测。
> 原始结果：`results.jsonl`；一键脚本：`bench/run_baseline.ps1`。

## 环境

| 项 | 值 |
|---|---|
| CPU / 内存 | AMD Ryzen 7 9800X3D (8C16T) / 31 GB（压测工具、server、worker 与依赖同机） |
| OS / Docker | Windows，Docker Desktop |
| MySQL / Redis / RabbitMQ | mysql:8.4（本机无 8.0 镜像，用 `deployments/docker-compose.local.yml` 覆盖）/ redis:7-alpine / rabbitmq:3.13-management |
| server / worker 实例数 | 1 / 1（worker 每个队列单消费者） |
| 连接池 | MySQL `MaxOpenConns=60`（见下方“基线前修复”），Redis `PoolSize=200` |
| 数据规模 | users=100,000；notes=100,000；follows≈3,250,000；5 个大 V 各 50,000 粉丝；普通用户平均关注 30（Zipf） |
| 关注页预热 | `seed -warm-inbox 2000`：用户 6~2005 各预置 500 条随机笔记于 Redis inbox（合成数据，用于测翻页深度） |

## 复现步骤

```bash
docker compose -f deployments/docker-compose.yml -f deployments/docker-compose.local.yml up -d mysql redis rabbitmq
make run-server ; make run-worker
go run ./cmd/seed -users 100000 -notes 100000 -bigv 5 -bigv-fans 50000 -avg-follow 30
go run ./cmd/seed -warm-inbox 2000
powershell -File bench/run_baseline.ps1
```

## 结果（200 并发，各 20s）

| 场景 | QPS | P50 | P95 | P99 | 错误 |
|---|---|---|---|---|---|
| following page-1（offset 分页） | 273 | 239ms | 269ms | 285ms | 0 |
| following page-10 | 283 | 239ms | 270ms | 285ms | 0 |
| following page-25 | 274 | 239ms | 269ms | 285ms | 0 |
| detail-hot（Zipf 热点 100 条） | 7,790 | 25ms | 36ms | 44ms | 0 |
| notfound（随机不存在 ID） | 2,581 | 77ms | 103ms | 118ms | 0 |
| like-burst（5000 用户点赞同一笔记） | 4,281（发送端） | 45ms | 62ms | 70ms | 0 |
| publish 大 V（5 并发 10s，仅 HTTP） | 664 | 7ms | 10ms | 12ms | 0 |

### 异步链路

| 指标 | 基线值 | 说明 |
|---|---|---|
| Feed 分发吞吐 | **≈ 990 次 inbox 写入/s**（单 worker） | 每粉丝 `ZADD`+`ZREMRANGEBYRANK` 两次串行 RTT；5 万粉丝的大 V 一条笔记约需 50s |
| 大 V 发帖积压 | 10s 发 6,638 条 → 全部积压在 `feed_fanout` | HTTP 发帖 QPS 与分发方式无关，吞吐瓶颈完全在 worker |
| 点赞积压消化 | 5,000 条 `like_event` 消化耗时 **≈ 46s（≈ 110 条/s）** | 逐条 `INSERT IGNORE` + `UPDATE like_count+1` |
| MySQL 行锁等待 | `Innodb_row_lock_waits` 增量 0 | 单消费者串行写，没有出现锁争用 |

## 基线观察（指导后续优化）

1. **关注页三个翻页深度延迟完全一样（P50≈239ms）**：Redis ZSet 取 ID 不是瓶颈，瓶颈在 `BatchByIDs`——每页 20 条各自 3 次 Redis `GET` 计数（共 60 次串行 RTT）+ 1 次 MySQL + 作者回填。游标分页本身不会让它变快，必须同时做批量化（MGET/pipeline）。
2. **分发吞吐 ≈ 990 writes/s**：纯串行 RTT 主导，pipeline 预期有数量级提升；推拉结合在此之上进一步消除大 V 的写放大。
3. **点赞链路**：逐条落库约 110 条/s，是 P3（Kafka 攒批）要对比的数字。**注意**：基线里没有观察到行锁等待（单消费者串行），所以简历里“防御行锁争用”的说法，实测上能证明的收益是**消化吞吐/DB 写次数**，不是锁等待下降；多 worker 并发消费同一热点笔记时才会出现锁争用，P3 里需单独构造该对照。
4. 不存在 ID 的请求 QPS 仅 2.6k、P50 77ms：每次请求先查 Redis `:notfound` 标记，TTL 30s 后会回源 MySQL，是 P4 布隆过滤器的对照。

## 基线前修复的问题

- **GORM 未配连接池**：200 并发时连接数无上限地增长，超过 MySQL `max_connections=151`，第一次基线 55% 请求报错（看起来像延迟升高）。已加 `SetMaxOpenConns(60)` 等。该修复是优化前的缺陷修复，已计入基线。
- `response.Fail` 之前会静默吞掉非业务错误，现在输出 `internal error` 日志。
- 同一数据集刚写完（MySQL redo log 仍在刷盘）时的头两轮压测出现过约 1% 的 500，之后在静置后的干净状态下三次重跑均 0 错误；原因没有定位到具体错误（当时尚无错误日志），已保留日志以便复现时排查。
