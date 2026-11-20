# LittleBlackBook 优化总报告（基线 vs 优化后）

> 同一台机器（AMD Ryzen 7 9800X3D / 31GB / Windows Docker Desktop）、同一份数据集（10 万用户 / 10 万笔记 / 约 325 万关注 / 5 个大 V 各 5 万粉）。
> 各阶段详细过程与原始数据：`baseline.md`、`p1.md`、`p2.md`、`p3.md`、`p4.md`、`p5.md`。

## 一、全链路实测对比汇总

| 能力 | 指标 | 基线（`baseline-v1`） | 优化后 | 提升 | 阶段报告 |
|---|---|---|---|---|---|
| **Feed 分发（写）** | Pipeline 单步加速 | ≈ 990 inbox writes/s | **≈ 171,079 writes/s** | **173×** | [p1.md](p1.md) |
| **推拉结合（写）** | 5% 大 V 混合流量分发 | 17.7 笔记/s（纯推+pipeline） | **286.7 笔记/s** | **16.2×** | [p1.md](p1.md) |
| **推拉结合（写）** | 0.5% 大 V 混合流量分发 | 74.7 笔记/s（纯推+pipeline） | **280.2 笔记/s** | **3.8×**（≈2% 时 **8×**） | [p1.md](p1.md) |
| **关注页翻页（读）** | 200 并发翻页 P50 / P99 | 239ms / 285ms（offset） | **52ms / ≈100ms**（热缓存游标） | **P50 4.6×**，吞吐 **≈13×** | [p1.md](p1.md) |
| **关注页翻页（读）** | 50 并发翻页 P50 / P99 | — | **17ms / 30–42ms** | 稳定 < 100ms | [p1.md](p1.md) |
| **点赞状态存储** | Redis `MEMORY USAGE`（10 万用户） | Set（385KB@1w / 4.77MB@10w） | **Bitmap（16.4KB）** | **节省 95.7%–99.7%** | [p2.md](p2.md) |
| **点赞状态存储** | Redis `MEMORY USAGE`（100 万用户） | Set（4.77MB@10w / 20.2MB@50w） | **Bitmap（131KB）** | **节省 97.3%–99.4%** | [p2.md](p2.md) |
| **点赞洪峰（5k 用户）** | API 发送 QPS / P50 | 4,281 / 45.2ms | **21,665 / 7.3ms** | **5.1×** | [p3.md](p3.md) |
| **Kafka 批折叠落库** | Worker 积压消化 / SQL 写次数 | ≈ 46s（110/s）/ 10,000 SQL | **1.234s（4,053/s）/ 20 SQL** | **吞吐 37×，SQL -99.8%** | [p3.md](p3.md) |
| **二级缓存** | 热点详情 200 并发 QPS / P99 | 7,790 / 44.1ms | **12,191 / 25.4ms**（L1 命中 **99.91%**) | **1.56× / P99 -42%** | [p4.md](p4.md) |
| **布隆防穿透** | 不存在 ID 200 并发 QPS / P99 | 2,581 / 118.3ms | **50,005 / 11.4ms**（DB 查询≈0） | **19.4× / P99 -90%** | [p4.md](p4.md) |
| **热点动态排行** | `GET /rank/hot?size=20` 200 并发 | 无 | **5,247 QPS / P50 34.8ms / P99 87.5ms** | 新增能力 | [p5.md](p5.md) |

## 二、对照简历原话的真实性审计与修改建议

> 建议按下方**修订后**的精确前提更新简历，面试时每条都能拿出可复现数据与边界条件：

1. **「推拉结合……写请求吞吐量提升 8 倍」**
   - 真实情况：HTTP 发布接口只发 MQ 不阻塞，真正受影响的是后台 **Feed 分发吞吐**；且纯靠 pipeline 就提升了 173 倍；在已 pipeline 基础上，推拉结合的倍数取决于大 V 发帖占比（0.5% → 3.8×，2% → ≈8×，5% → 16.2×）。
   - 建议改写：**「针对普通用户与头部大 V 差异设计推拉结合架构 + Redis Pipeline 分批写，在 2% 大 V 发帖占比下分发吞吐相比纯推模式提升 8 倍（5% 占比达 16 倍）」**。

2. **「游标分页……翻页耗时稳定在 100ms 以内」**
   - 真实情况：在 ≤ 200 并发且“关注大 V 列表”缓存已预热时成立（50 并发 P99 30–42ms，200 并发 P50 52ms / P99 ≈ 100ms）；冷缓存第 1 页曾因 2000 用户同时查大 V 列表出现 P95 698ms 惊群。
   - 建议改写：**「结合 `ts:noteId` 复合游标分页与批量计数 `MGET` 优化，200 并发热缓存下关注页翻页 P50 由 239ms 降至 52ms（50 并发 P99 < 45ms）」**。

3. **「采用 Redis Bitmap 记录点赞状态，空间占用相比传统 Set 降低 90% 以上」**
   - 真实情况：热点笔记（10 万用户下赞 ≥ 1 万、百万用户下赞 ≥ 10 万）省 **95%–99%**；长尾冷门笔记（低点赞高 userID）用 Bitmap 反而更占空间。
   - 建议改写：**「在热点笔记场景下采用 Redis Bitmap + Lua 原子判重，空间占用相比传统 Set 降低 95% 以上」**。

4. **「通过 Kafka 批量削峰异步持久化至 MySQL，有效防御突发流量对底层数据库的高频行锁争用」**
   - 真实情况：5,000 用户同时点赞同一热点笔记，积压消化由 ≈ 46s（110 条/s）降至 1.234s（4,053 条/s，37×），MySQL 写 SQL 由 10,000 次降至 20 次（-99.8%）。
   - 建议改写：**「基于 Kafka 按 `noteId` 分区有序消费，消费端按 500 条/100ms 攒批折叠落库，使 5k 并发热点点赞落库 SQL 减少 99.8%，积压消化吞吐提升 37 倍」**。

5. **「BigCache + Redis 二级缓存 + 分布式布隆过滤器」**
   - 真实情况：BigCache L1 命中率 99.91%，热点详情 QPS +56%；自研基于 Redis Bitmap 的分布式布隆过滤器（替代不可拉取的 RedisBloom 镜像）使不存在 ID 查询 QPS 由 2.6k 升至 50k（19.4×），MySQL `Com_select` 增量为 1。
   - 技术栈中的 `JMeter`：当前由 Go 自研压测工具 `cmd/bench` 完成；若简历保留 JMeter，建议替换为 `Go 压测工具` 或后续补一份 `.jmx` 脚本对齐。

## 三、一键复现命令

```bash
# 1. 起环境（MySQL 8.4 + Redis 7 + Kafka KRaft 3.9）
docker compose -f deployments/docker-compose.yml -f deployments/docker-compose.local.yml up -d mysql redis kafka
# 2. 启动服务与消费者
go run ./cmd/server
go run ./cmd/worker
# 3. 造数与预热（10 万用户 / 10 万笔记 / 325 万关注）
go run ./cmd/seed -users 100000 -notes 100000 -bigv 5 -bigv-fans 50000 -avg-follow 30
go run ./cmd/seed -warm-inbox 2000
# 4. 各专项压测
pwsh -File bench/run_mixed.ps1 -Label "push-pull" -Ratio 0.05 -Total 2000
pwsh -File bench/bench_bitmap_mem.ps1
pwsh -File bench/run_like_kafka.ps1
pwsh -File bench/run_p4.ps1
go run ./cmd/bench -scenario hot-rank -c 200 -d 20s
```
