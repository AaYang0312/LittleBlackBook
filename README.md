<p align="center">
  <img src="docs/assets/banner.svg" alt="LittleBlackBook — 高并发社交 Feed 后端与 Compose 客户端" width="100%" />
</p>

<p align="center">
  <b>LittleBlackBook（小红书风格高并发社区）</b> · 推拉结合社交 Feed 后端 + Jetpack Compose 原生 Android 客户端
</p>

<p align="center">
  <img alt="Go" src="https://img.shields.io/badge/Go-1.27+-00ADD8?style=flat-square&logo=go&logoColor=white" />
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin_2.1-Jetpack_Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white" />
  <img alt="MySQL" src="https://img.shields.io/badge/MySQL-8-4479A1?style=flat-square&logo=mysql&logoColor=white" />
  <img alt="Redis" src="https://img.shields.io/badge/Redis-7-DC382D?style=flat-square&logo=redis&logoColor=white" />
  <img alt="Kafka" src="https://img.shields.io/badge/Apache_Kafka-KRaft_3.9-231F20?style=flat-square&logo=apachekafka&logoColor=white" />
  <img alt="Docker" src="https://img.shields.io/badge/Docker-Compose-2496ED?style=flat-square&logo=docker&logoColor=white" />
</p>

<p align="center">
  <a href="#-客户端预览">客户端预览</a> ·
  <a href="#-核心特性">核心特性</a> ·
  <a href="#-架构">架构</a> ·
  <a href="#-性能实测">性能实测</a> ·
  <a href="#-接口概览">接口概览</a> ·
  <a href="#-快速开始">快速开始</a> ·
  <a href="#-文档">文档</a>
</p>

---

LittleBlackBook 是一个面向**高并发读、海量写计数与热点防穿透**场景的小红书风格图文社区全栈项目。后端采用模块化单体架构（`cmd/server` + `cmd/worker`），打通推拉结合 Timeline、Redis Bitmap 状态判重、Kafka 分区攒批折叠落库、BigCache + Redis 二级缓存、分布式布隆过滤器与 24 小时动态热榜，并提供配套压测工具与全链路实测报告；客户端基于 **Kotlin + Jetpack Compose + Material 3** 构建，完整覆盖发现瀑布流、关注动态、24 小时热榜、多图发布、楼中楼评论与个人主页。

> 后端各业务模块（`user` / `note` / `interaction` / `feed` / `rank`）严格隔离 repository 访问，只通过服务接口交互，模块边界即未来微服务拆分边界；所有性能结论均配有可复现的压测脚本与原始数据，见 [docs/benchmark/report.md](docs/benchmark/report.md)。

## 📱 客户端预览

Android 客户端（[android/](android/)）基于 Jetpack Compose、Hilt、Retrofit、OkHttp、Coil 与 DataStore 实现，实机 / 模拟器运行效果如下：

<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/assets/screenshots/discover.png" alt="发现页双列瀑布流" width="210" />
      <br /><sub><b>发现 · 双列瀑布流</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshots/following.png" alt="关注页推拉动态流" width="210" />
      <br /><sub><b>关注 · 推拉动态流</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshots/hot-rank.png" alt="24小时动态热榜" width="210" />
      <br /><sub><b>热榜 · 24h 时间衰减</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshots/profile.png" alt="个人主页与我的笔记" width="210" />
      <br /><sub><b>我的 · 资料与笔记</b></sub>
    </td>
  </tr>
</table>

> 客户端默认连接 Android 模拟器宿主机地址 `http://10.0.2.2:8080/api/v1/`，MinIO 图片公网地址默认指向 `10.0.2.2:9000`；可在 App 内直接注册新账号或切换不同用户测试关注流、点赞收藏与楼中楼评论。

## ✨ 核心特性

| 能力 | 说明 |
| --- | --- |
| 🔀 **推拉结合 Feed 流** | 普通作者写粉丝 `inbox`（Redis Pipeline 500 条分批写），大 V（粉丝数 ≥ 阈值）写自身 `outbox`；读关注页时归并并支持 `ts:noteId` 复合游标分页与 MySQL 兜底回源 |
| 🧮 **Bitmap 原子判重** | 点赞与收藏状态采用 Redis Bitmap + Lua 原子脚本判重，配合批量 `GETBIT` 回填，热点笔记相比传统 Set 节省 **95%–99%** 内存 |
| 📨 **Kafka 分区批折叠** | `like_event` 按 `noteId` 分区保证同笔记有序消费，Worker 按 `500 条 / 100ms` 攒批折叠落库，失败重试 3 次转入 `.dlq` 死信队列 |
| ⚡ **二级缓存 + 跨实例失效** | 笔记详情采用 BigCache（L1 本地缓存）+ Redis 7（L2），通过 Redis Pub/Sub 广播跨实例缓存失效，配合 `singleflight` 防止热点击穿 |
| 🛡️ **分布式布隆防穿透** | 基于 Redis Bitmap + double hashing 自研分布式布隆过滤器，服务启动预热全量笔记 ID，拦截非法 ID 穿透查询 |
| 🔥 **24 小时热点动态排行** | 点赞/收藏/评论实时写入小时分桶 ZSet，后台定时按指数时间衰减 `ZUNIONSTORE` 归并生成全站 24h 热榜 |
| 💬 **楼中楼评论与图床** | 雪花算法生成全局唯一笔记/评论 ID；支持两级楼中楼评论、回复分页与作者信息批量回填；MinIO S3 兼容存储多图与用户头像 |
| 📊 **可观测与可复现压测** | 内置 Prometheus `/metrics` 与 `pprof`（Server `:9100` / Worker `:9101`），配套 `cmd/seed` 百万级造数与 `cmd/bench` 多场景压测工具 |
| 📱 **原生 Compose 客户端** | 涵盖发现瀑布流、关注卡片流、24h 热榜、多图发布、笔记详情（画廊 + 楼中楼评论 + 关注/点赞/收藏）、个人主页编辑与 401 自动跳回登录页 |

## 🧭 架构

```mermaid
flowchart LR
  C["Android 客户端<br/>Jetpack Compose"] -->|HTTP / JWT| S["cmd/server<br/>Gin API (:8080)"]
  B["压测与调试<br/>cmd/bench · Swagger"] -->|HTTP| S

  S --> L1[("BigCache (L1)<br/>热点详情本地缓存")]
  S --> R[("Redis 7 (L2)<br/>Bitmap · 布隆 · 热榜 · Timeline")]
  S --> DB[("MySQL 8<br/>关系数据与计数事实源")]
  S --> M[("MinIO<br/>笔记多图与头像")]

  S -->|"feed_fanout / like_event<br/>(key=noteId)"| K["Apache Kafka<br/>KRaft"]
  K --> W["cmd/worker<br/>异步消费者 (:9101)"]
  W -->|"500条/100ms 批折叠落库"| DB
  W -->|"普通作者写 inbox / 大 V 写 outbox"| R
  W -.->|"重试 3 次失败"| DLQ["*.dlq 死信主题"]
```

- **`cmd/server`**：Gin HTTP API 服务（`:8080`），独立端口暴露 Prometheus `/metrics` 与 `pprof`（`:9100`），启动时自动预热分布式布隆过滤器与热榜定时归并任务
- **`cmd/worker`**：独立消费进程（`:9101` 指标与 `pprof`），消费 `feed_fanout` 与 `like_event`，负责 Feed 扇出与计数/明细批量折叠落库
- **模块化分层**：`internal/{user,note,interaction,feed,rank}` 均遵循 `handler → service → repository` 分层，禁止跨模块 import repository

**核心高并发写入链路（发帖分发 & 热点点赞削峰）**

```mermaid
sequenceDiagram
  participant App as Android / Client
  participant API as cmd/server (Gin)
  participant Redis as Redis 7 (Bitmap / Timeline)
  participant Kafka as Kafka (KRaft)
  participant Worker as cmd/worker
  participant MySQL as MySQL 8

  rect rgb(255, 245, 246)
    Note over App,MySQL: 场景一：发布笔记（推拉结合分发）
    App->>API: POST /api/v1/notes
    API->>MySQL: 写入笔记（雪花 ID）
    API->>Redis: 更新布隆过滤器 & 失效缓存
    API->>Kafka: 投递 feed_fanout
    API-->>App: 立即返回笔记详情
    Kafka->>Worker: 消费 feed_fanout
    alt 普通作者（粉丝 < 阈值）
      Worker->>Redis: Pipeline 500条分批写入粉丝 inbox
    else 大 V（粉丝 ≥ 阈值）
      Worker->>Redis: 仅写入作者 outbox（读时拉取归并）
    end
  end

  rect rgb(245, 248, 255)
    Note over App,MySQL: 场景二：热点点赞（Bitmap 判重 + 批折叠落库）
    App->>API: POST /api/v1/notes/{id}/like
    API->>Redis: Lua 原子 GETBIT/SETBIT + INCR + 热榜小时桶
    API->>Kafka: 投递 like_event (key=noteId)
    API-->>App: 毫秒级返回成功
    Kafka->>Worker: 按 noteId 分区攒批（500条 / 100ms）
    Worker->>MySQL: 折叠聚合 Delta 批量落库
  end
```

## 📊 性能实测

> 测试环境：AMD Ryzen 7 9800X3D / 31GB / Windows Docker Desktop；统一数据集：**10 万用户 / 10 万笔记 / 约 325 万关注 / 5 个大 V（各 5 万粉）**。完整口径、边界条件与分阶段原始记录见 [优化总报告](docs/benchmark/report.md)。

| 能力 | 指标 | 基线（`baseline-v1`） | 优化后 | 提升 | 详情 |
| --- | --- | --- | --- | --- | --- |
| **Feed 分发（写）** | Pipeline 单步加速 | ≈ 990 inbox writes/s | **≈ 171,079 writes/s** | **173×** | [p1.md](docs/benchmark/p1.md) |
| **推拉结合（写）** | 2%–5% 大 V 混合流量分发 | 17.7 笔记/s（5% 占比纯推） | **286.7 笔记/s** | **8×–16.2×** | [p1.md](docs/benchmark/p1.md) |
| **关注页翻页（读）** | 200 并发热缓存 P50 / P99 | 239ms / 285ms（offset） | **52ms / ≈100ms**（游标） | **P50 4.6×**，50 并发 P99 30–42ms | [p1.md](docs/benchmark/p1.md) |
| **点赞状态存储** | Redis `MEMORY USAGE`（热点） | Set（385KB@1w / 20.2MB@50w） | **Bitmap（16.4KB / 131KB）** | **节省 95.7%–99.7%** | [p2.md](docs/benchmark/p2.md) |
| **点赞洪峰（5k 用户）** | API 发送 QPS / P50 | 4,281 / 45.2ms | **21,665 / 7.3ms** | **5.1×** | [p3.md](docs/benchmark/p3.md) |
| **Kafka 批折叠落库** | Worker 积压消化 / SQL 次数 | ≈ 46s（110/s）/ 10,000 SQL | **1.234s（4,053/s）/ 20 SQL** | **吞吐 37×，SQL -99.8%** | [p3.md](docs/benchmark/p3.md) |
| **二级缓存** | 热点详情 200 并发 QPS / P99 | 7,790 / 44.1ms | **12,191 / 25.4ms**（L1 命中 **99.91%**) | **1.56× / P99 -42%** | [p4.md](docs/benchmark/p4.md) |
| **布隆防穿透** | 不存在 ID 200 并发 QPS / P99 | 2,581 / 118.3ms | **50,005 / 11.4ms**（DB 查询 ≈ 0） | **19.4× / P99 -90%** | [p4.md](docs/benchmark/p4.md) |
| **热点动态排行** | `GET /rank/hot?size=20` 200 并发 | — | **5,247 QPS / P50 34.8ms / P99 87.5ms** | 稳定 < 90ms | [p5.md](docs/benchmark/p5.md) |

## 🔌 接口概览

所有业务接口统一挂载在 `/api/v1` 前缀下，交互式文档访问 **http://localhost:8080/swagger/index.html**，健康检查访问 `GET /healthz`。

| 模块 | 接口 | 鉴权 | 说明 |
| --- | --- | --- | --- |
| **用户** | `POST /users/register` `POST /users/login` | 公开 | 注册与登录（签发 JWT） |
| **用户** | `GET/PUT /users/me` `POST /users/me/avatar` | JWT | 查询/更新个人资料、上传头像至 MinIO |
| **笔记** | `GET /notes/latest` `GET /notes/{id}` `GET /users/{id}/notes` | 可选 JWT | 发现页瀑布流、详情（L1/L2 + 布隆）、用户笔记游标列表 |
| **笔记** | `POST /notes` `DELETE /notes/{id}` `POST /notes/images` | JWT | 发布/删除笔记、上传笔记图片至 MinIO |
| **关系** | `POST /users/{id}/follow` `DELETE /users/{id}/follow` | JWT | 关注与取消关注 |
| **互动** | `POST/DELETE /notes/{id}/like` `POST/DELETE /notes/{id}/collect` | JWT | 点赞与收藏（Bitmap + Lua 原子判重 + 异步批折叠） |
| **评论** | `POST/GET /notes/{id}/comments` `GET /notes/{id}/comments/{cid}/replies` | JWT | 发表评论、两级楼中楼列表与子回复游标加载 |
| **Feed** | `GET /feed/following` | JWT | 关注页 Feed（推拉结合 + `ts:noteId` 复合游标分页） |
| **热榜** | `GET /rank/hot` | 可选 JWT | 24 小时热点动态排行（小时分桶 + 时间衰减） |
| **内网维护** | `POST /internal/rebuild-counts` | 内网 | 从 MySQL 重建 Redis 计数与点赞/收藏 Bitmap |

## 🛠️ 技术栈

| 层面 | 技术选型 | 说明 |
| --- | --- | --- |
| **后端服务** | Go 1.27 · Gin · GORM · JWT | 模块化分层（`handler → service → repository`） |
| **关系存储** | MySQL 8 | 用户、笔记、关注、点赞、收藏、评论事实源 |
| **缓存与防穿透** | BigCache (L1) · Redis 7 (L2) · `singleflight` | Pub/Sub 跨实例失效、Bitmap 判重、布隆过滤器、ZSet Timeline/热榜 |
| **消息与对象存储** | Apache Kafka (KRaft 3.9) · MinIO · Snowflake | 分区攒批折叠 + DLQ、S3 兼容图床、雪花分布式 ID |
| **可观测与压测** | Prometheus · pprof · Swagger · `cmd/bench` | 指标监控、性能剖析、接口文档与压测套件 |
| **Android 客户端** | Kotlin 2.1 · Jetpack Compose · Material 3 · Hilt | Retrofit + OkHttp + Kotlinx Serialization + Coil + DataStore |

## 🚀 快速开始

### 环境要求

- Docker 与 Docker Compose v2
- Go 1.27+
- 运行 Android 客户端需 JDK 17、Android SDK（`compileSdk 35`）及模拟器或真机

### 1. 启动基础设施与后端服务

```bash
git clone https://github.com/AaYang0312/LittleBlackBook.git
cd LittleBlackBook

# 启动 MySQL、Redis、Kafka、MinIO（如使用本地已有镜像可叠加 docker-compose.local.yml）
docker compose -f deployments/docker-compose.yml up -d
# 或本地覆盖模式：
# docker compose -f deployments/docker-compose.yml -f deployments/docker-compose.local.yml up -d mysql redis kafka minio

# 启动 HTTP API 服务（:8080）与 Kafka Worker（建议分两个终端运行）
make run-server
make run-worker
```

可选：初始化压测规模数据集（10 万用户 / 10 万笔记 / 约 325 万关注，默认密码 `123456`）：

```bash
make seed
```

| 服务 | 地址 | 说明 |
| --- | --- | --- |
| API 服务 | http://localhost:8080 | 核心 REST 接口（`/api/v1`） |
| Swagger 文档 | http://localhost:8080/swagger/index.html | 在线接口调试 |
| 健康检查 | http://localhost:8080/healthz | 检查 MySQL & Redis 连通性 |
| Server 监控 | http://localhost:9100/metrics | Prometheus 指标与 `pprof` |
| Worker 监控 | http://localhost:9101/metrics | 消费批折叠与 DLQ 指标 |
| MySQL / Redis / Kafka | `127.0.0.1:3306` / `6379` / `9092` | 核心存储与消息队列 |
| MinIO API / Console | http://localhost:9000 / http://localhost:9001 | 默认账号密码 `minioadmin` |

### 2. 编译并运行 Android 客户端

客户端默认配置面向 Android 模拟器（[android/app/build.gradle.kts](android/app/build.gradle.kts) 中 `API_BASE_URL` 默认为 `http://10.0.2.2:8080/api/v1/`，[configs/config.yaml](configs/config.yaml) 中 `minio.public_endpoint` 默认为 `10.0.2.2:9000`）。

```bash
cd android
./gradlew assembleDebug
./gradlew installDebug      # 需提前启动 Android 模拟器或连接真机
```

> 真机演示时，请将 `android/app/build.gradle.kts` 的 `API_BASE_URL` 与 `configs/config.yaml` 的 `minio.public_endpoint` 改为宿主机局域网 IP。

## 📁 项目结构

```text
LittleBlackBook/
├── cmd/
│   ├── server/              # Gin HTTP 服务入口（:8080，监控 :9100）
│   ├── worker/              # Kafka 异步消费进程（Feed 扇出 & 点赞批折叠，监控 :9101）
│   ├── seed/                # 压测造数与 inbox 预热工具
│   └── bench/               # 多场景并发压测工具（following / detail / notfound / like-burst / publish / hot-rank）
├── internal/
│   ├── user/                # 注册、登录、资料编辑与头像上传
│   ├── note/                # 笔记发布/删除、发现流、L1/L2 详情缓存与布隆防穿透
│   ├── interaction/         # 关注、Bitmap 点赞/收藏、批折叠落库、楼中楼评论
│   ├── feed/                # 推拉结合 Timeline、复合游标分页与 MySQL 回源
│   ├── rank/                # 24 小时分桶时间衰减热榜
│   └── pkg/                 # bloom / cache / config / counter / db / errs / metrics / middleware / mq / response / snowflake / storage
├── android/                 # Kotlin + Jetpack Compose + Hilt 原生 Android 客户端
│   └── app/src/
│       ├── main/java/com/xbs/app/
│       │   ├── data/        # Retrofit API、OkHttp 拦截器、DataStore TokenStore、Repository
│       │   ├── di/          # Hilt 网络与仓库依赖注入
│       │   ├── navigation/  # 底部 5 Tab 与详情/发布/鉴权导航
│       │   └── ui/          # auth / discover / following / rank / publish / detail / profile / common / theme
│       └── test/            # JUnit + MockWebServer + Turbine 单元测试
├── bench/                   # PowerShell 专项压测复现脚本
├── configs/                 # config.yaml 运行配置
├── deployments/             # Docker Compose 编排（含本地镜像覆盖配置）
├── docs/
│   ├── assets/              # README Banner 与客户端实机截图
│   ├── benchmark/           # 基线与 P1–P5 分阶段实测报告及原始 JSONL 数据
│   ├── superpowers/         # 系统架构设计与实施计划文档
│   └── swagger/             # 自动生成的 OpenAPI / Swagger 文档
├── scripts/                 # 端到端冒烟验证脚本（e2e.sh）
└── sql/                     # MySQL 建表 DDL 与迁移脚本
```

## 🧪 开发、测试与压测

```bash
# 后端单元测试
go test ./...

# 后端端到端冒烟测试（需已启动 server 与 worker）
make e2e

# Android 客户端单元测试（Repository / ViewModel / 401 拦截器链路）
cd android && ./gradlew testDebugUnitTest

# 专项压测复现（详见 docs/benchmark/report.md）
go run ./cmd/seed -users 100000 -notes 100000 -bigv 5 -bigv-fans 50000 -avg-follow 30
go run ./cmd/seed -warm-inbox 2000
pwsh -File bench/run_mixed.ps1 -Label "push-pull" -Ratio 0.05 -Total 2000
pwsh -File bench/bench_bitmap_mem.ps1
pwsh -File bench/run_like_kafka.ps1
pwsh -File bench/run_p4.ps1
go run ./cmd/bench -scenario hot-rank -c 200 -d 20s
```

## 📚 文档

| 文档 | 内容 |
| --- | --- |
| [docs/benchmark/report.md](docs/benchmark/report.md) | 全链路基线 vs 优化总报告与一键复现命令 |
| [docs/benchmark/baseline.md](docs/benchmark/baseline.md) | `baseline-v1` 优化前基线压测记录 |
| [docs/benchmark/p1.md](docs/benchmark/p1.md) | Feed Pipeline 扇出 + 推拉结合 + 游标分页实测 |
| [docs/benchmark/p2.md](docs/benchmark/p2.md) | Redis Bitmap vs Set 内存对比与 Lua 判重实测 |
| [docs/benchmark/p3.md](docs/benchmark/p3.md) | Kafka KRaft 分区批折叠削峰与 DLQ 实测 |
| [docs/benchmark/p4.md](docs/benchmark/p4.md) | BigCache + Redis 二级缓存与布隆防穿透实测 |
| [docs/benchmark/p5.md](docs/benchmark/p5.md) | 24 小时热点动态排行压测记录 |
| [docs/swagger/swagger.yaml](docs/swagger/swagger.yaml) | OpenAPI / Swagger 接口定义 |
| [docs/superpowers/specs/2026-07-30-xhs-demo-design.md](docs/superpowers/specs/2026-07-30-xhs-demo-design.md) | 初始架构设计与模块边界说明 |

## 🗺️ Roadmap

- [ ] 笔记全文搜索与标签分类筛选
- [ ] 私信 / 互动消息通知（点赞、评论、新增粉丝推送）
- [ ] 关注流卡片点赞/收藏状态批量回填与刷新同步
- [ ] 容器化一键打包后端与 CI 自动化测试工作流

## 🤝 参与贡献

欢迎通过 Issue 反馈问题或提交 Pull Request 改进功能、文档与压测场景。

如果这个项目对你有帮助，欢迎点一个 ⭐️。
