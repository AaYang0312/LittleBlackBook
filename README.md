# LittleBlackBook（xhs-demo）小红书风格高并发社区后端

一个面向**高并发读、海量写计数与热点防穿透**场景的社交 Feed 后端系统：推拉结合 Timeline、Redis Bitmap 状态判重、Kafka 分区攒批折叠落库、BigCache + Redis 二级缓存、分布式布隆过滤器、小时分桶热点动态排行。

模块化单体架构（`cmd/server` + `cmd/worker`），模块边界即未来微服务边界。全链路实测报告见 [docs/benchmark/report.md](docs/benchmark/report.md)。

## 技术栈

| 组件 | 选型 | 备注 |
|---|---|---|
| 语言/框架 | Go + Gin + GORM | 模块化分层（handler → service → repository） |
| 数据库 | MySQL 8 | 关系数据 + 计数持久化（事实源） |
| 缓存 | BigCache (L1) + Redis 7 (L2) | Pub/Sub 跨实例失效、Bitmap 判重、ZSet timeline/热榜 |
| 消息队列 | Apache Kafka (KRaft) | `feed_fanout`、`like_event`（按 `noteId` 分区）+ DLQ |
| 防穿透 | 分布式布隆过滤器 | 基于 Redis Bitmap + double hashing 实现 |
| 对象存储 | MinIO | 笔记图片，S3 兼容 API |
| ID 生成 | 雪花算法（bwmarrin/snowflake） | 笔记/评论 ID |
| 并发原语 | golang.org/x/sync singleflight | 防缓存击穿 |
| 监控与压测 | Prometheus + pprof + `cmd/bench` | HTTP/MQ/Cache/Bloom 指标与可复现压测工具 |
| 部署 | Docker Compose | MySQL / Redis / Kafka / MinIO |

## 架构

```text
                 ┌────────────┐   feed_fanout    ┌──────────┐
 client ──HTTP──►│ cmd/server │─────────────────►│  Kafka   │──► cmd/worker ──► MySQL(批折叠落库)
                 │  (Gin API) │   like_event     └──────────┘        │
                 └──┬──┬──┬──┬┘   (key=noteId)                       ▼
                    │  │  │  │                             普通作者写 inbox / 大 V 写 outbox
          BigCache  │  │  │  │  Redis (L2 / Bitmap / 布隆 / 热榜 / 计数)
            (L1)    ▼  ▼  ▼  ▼
                     MySQL / MinIO
```

- **cmd/server**：Gin HTTP 服务（`:8080`），暴露 Prometheus `/metrics` 与 `pprof`（`:9100`）
- **cmd/worker**：独立消费进程（`:9101` 指标），消费 `feed_fanout` 与 `like_event`（500 条 / 100ms 攒批折叠落库），失败重试 3 次进对应 `.dlq`
- **内部模块**：`user`、`note`、`interaction`、`feed`、`rank`，禁止跨模块 import repository，只通过服务接口交互

## 快速开始

```bash
docker compose -f deployments/docker-compose.yml -f deployments/docker-compose.local.yml up -d mysql redis kafka
make run-server      # 启动 HTTP 服务（:8080）
make run-worker      # 启动 Kafka worker（另开终端）
make seed            # 造压测数据（10 万用户/笔记，325 万关注）
```

- Swagger 文档：http://localhost:8080/swagger/index.html
- 健康检查：`curl localhost:8080/healthz`
- 核心接口（前缀 `/api/v1`）：

| 接口 | 说明 |
|---|---|
| `POST /users/register` `POST /users/login` `GET/PUT /users/me` `POST /users/me/avatar` | 用户（注册/登录/资料/头像） |
| `POST /notes` `GET /notes/{id}` `GET /notes/latest` `DELETE /notes/{id}` `POST /notes/images` | 笔记（详情含 L1/L2 缓存 + 布隆防穿透） |
| `GET /users/{id}/notes` | 用户笔记列表（游标分页） |
| `POST/DELETE /users/{id}/follow` | 关注/取关 |
| `POST/DELETE /notes/{id}/like` `POST/DELETE /notes/{id}/collect` | 点赞/收藏（Redis Bitmap + Lua 原子判重） |
| `POST /notes/{id}/comments` `GET /notes/{id}/comments` `GET /notes/{id}/comments/{cid}/replies` | 评论楼中楼与作者回填 |
| `GET /feed/following` | 关注页 Feed（推拉结合 + `ts:noteId` 游标分页 + MySQL 回源） |
| `GET /rank/hot` | 24 小时热点动态排行（小时分桶 + 时间衰减归并） |
| `POST /internal/rebuild-counts` | 计数与 Bitmap 重建（内网接口） |

## 实测亮点（详见 [report.md](docs/benchmark/report.md)）

- **Feed 推拉结合 + Pipeline**：Pipeline 使单 worker 分发写吞吐提升 **173×**（990 → 171k writes/s）；在此基础上，推拉结合在 2%–5% 大 V 发帖占比下再提升 **8×–16.2×**；200 并发热缓存关注页翻页 P50 由 **239ms 降至 52ms**（50 并发 P99 30–42ms）。
- **Bitmap 点赞状态**：热点笔记（10 万用户下赞 ≥ 1 万、百万用户下赞 ≥ 10 万）空间占用相比 Set 降低 **95%–99%**。
- **Kafka 批折叠削峰**：5,000 用户并发点赞同一热点笔记，积压消化由 **46s 降至 1.23s（37×）**，MySQL 写 SQL 由 10,000 次降至 **20 次（-99.8%）**。
- **二级缓存 + 分布式布隆**：L1 命中率 **99.91%**，热点详情 QPS 提升 **1.56×**；非法 ID 穿透攻击 QPS 由 2.6k 升至 **50k（19.4×）**，MySQL 查询接近 **0**。
- **热点动态排行**：`GET /rank/hot?size=20` 200 并发达 **5,247 QPS**（P50 34.8ms，P99 87.5ms）。
