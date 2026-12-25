# 音乐歌单智能推荐系统 · 微服务实现方案与设计文档

> 上位文档：[总体设计方案](../音乐歌单智能推荐系统-总体设计方案.md)
> 架构总图：[音乐歌单智能推荐系统-架构图.png](../音乐歌单智能推荐系统-架构图.png)
> 版本：v1.0（2026-12-22）

本目录包含 14 个部署进程（13 个 Java/Spring Boot 服务 + 1 个 Python FastAPI 算法引擎）的详细实现方案与设计文档。每份文档都包含：服务定位与边界、架构与数据流图、模块结构、对外/对内接口、核心流程、数据模型、缓存与消息、配置、关键代码骨架、测试要点。

---

## 1. 文档索引

| 序号 | 服务 | 端口 | 独立库 | 文档 | 架构与数据流图 |
|---|---|---|---|---|---|
| 01 | gateway-service | 8080 | 无 | [01-gateway-service.md](./01-gateway-service.md) | [PNG](./diagrams/01-gateway-service.png) / [SVG](./diagrams/01-gateway-service.svg) |
| 02 | auth | 8081 | `music_auth` | [02-auth.md](./02-auth.md) | [PNG](./diagrams/02-auth.png) / [SVG](./diagrams/02-auth.svg) |
| 03 | audit-service | 8082 | `music_audit` | [03-audit-service.md](./03-audit-service.md) | [PNG](./diagrams/03-audit-service.png) / [SVG](./diagrams/03-audit-service.svg) |
| 04 | file-service | 8083 | `music_file` | [04-file-service.md](./04-file-service.md) | [PNG](./diagrams/04-file-service.png) / [SVG](./diagrams/04-file-service.svg) |
| 05 | notify-service | 8084 | `music_notify` | [05-notify-service.md](./05-notify-service.md) | [PNG](./diagrams/05-notify-service.png) / [SVG](./diagrams/05-notify-service.svg) |
| 06 | catalog-service | 8085 | `music_catalog` | [06-catalog-service.md](./06-catalog-service.md) | [PNG](./diagrams/06-catalog-service.png) / [SVG](./diagrams/06-catalog-service.svg) |
| 07 | search-service | 8087 | 无（ES） | [07-search-service.md](./07-search-service.md) | [PNG](./diagrams/07-search-service.png) / [SVG](./diagrams/07-search-service.svg) |
| 08 | playlist-service | 8086 | `music_playlist` | [08-playlist-service.md](./08-playlist-service.md) | [PNG](./diagrams/08-playlist-service.png) / [SVG](./diagrams/08-playlist-service.svg) |
| 09 | behavior-service | 8088 | `music_behavior` | [09-behavior-service.md](./09-behavior-service.md) | [PNG](./diagrams/09-behavior-service.png) / [SVG](./diagrams/09-behavior-service.svg) |
| 10 | recommend-service | 8089 | `music_recommend` | [10-recommend-service.md](./10-recommend-service.md) | [PNG](./diagrams/10-recommend-service.png) / [SVG](./diagrams/10-recommend-service.svg) |
| 11 | recommend-engine | 8090 | 无（纯计算） | [11-recommend-engine.md](./11-recommend-engine.md) | [PNG](./diagrams/11-recommend-engine.png) / [SVG](./diagrams/11-recommend-engine.svg) |
| 12 | social-service | 8091 | `music_social` | [12-social-service.md](./12-social-service.md) | [PNG](./diagrams/12-social-service.png) / [SVG](./diagrams/12-social-service.svg) |
| 13 | listen-service | 8092 | `music_listen` | [13-listen-service.md](./13-listen-service.md) | [PNG](./diagrams/13-listen-service.png) / [SVG](./diagrams/13-listen-service.svg) |
| 14 | stats-service | 8093 | `music_stats` | [14-stats-service.md](./14-stats-service.md) | [PNG](./diagrams/14-stats-service.png) / [SVG](./diagrams/14-stats-service.svg) |

> 跨服务核心业务链路实施计划：[15-用户侧核心链路实现计划.md](./15-用户侧核心链路实现计划.md)

---

## 2. 全局约定

### 2.1 技术基线

| 项目        | 约定                                                                        |
| --------- | ------------------------------------------------------------------------- |
| JDK / 构建  | JDK 21，Maven 多模块，父 POM 统一依赖版本                                             |
| 框架        | Spring Boot 3.3.x + Spring Cloud 2023.0.x + Spring Cloud Alibaba 2023.0.x |
| 服务发现 / 配置 | Nacos；共享配置 `music-common.yaml`，各服务独立 `application.yml`                    |
| 网关        | Spring Cloud Gateway（WebFlux），唯一对外入口                                      |
| 鉴权        | JWT（HS256）+ Redis 令牌版本，网关统一验签，业务服务 `@AdminOnly` 校验角色                |
| ORM / 数据库 | MyBatis-Plus + MySQL 8；每服务独立 schema，单库单表，禁止跨库 JOIN 与外键                    |
| 缓存 / 会话   | Redis 7；Redisson 用于分布式锁                                                   |
| 消息队列      | RabbitMQ 3.13，topic exchange `music.topic`，死信 `music.dlx` / `music.dlq`   |
| 对象存储      | MinIO，统一经 file-service 操作                                                 |
| 全文检索      | Elasticsearch 8 + IK 分词，search-service 维护索引                               |
| 算法引擎      | Python 3.11+ + FastAPI，无状态，仅 recommend-service 调用                         |

### 2.2 分层与包结构

```
com.<org>.music.<service>
├── controller        对外接口（/api/**、/api/admin/**）
├── internal          内部接口（/internal/**，供 Feign 调用）
├── service           业务编排、事务边界
├── mapper            MyBatis-Plus Mapper
├── entity            数据库实体
├── dto               请求/响应 DTO（或放 music-api）
├── feign            调用其他服务的 Feign 接口
├── mq                生产者 / 消费者
├── config            Redis、RabbitMQ、JWT 验签、异常处理配置
└── constant          枚举与常量
```

`music-common`：统一返回 `Result<T>`、`PageResult<T>`、业务异常 `BizException`、全局异常处理、内部接口 Token 拦截器、日志脱敏工具、MQ 常量。
`music-api`：跨服务 Feign 接口与共享 DTO（按服务拆子包）。

### 2.3 HTTP 响应与错误码

```json
// 成功
{ "code": 0, "message": "ok", "data": {}, "traceId": "..." }
// 失败
{ "code": 40001, "message": "候选歌单不存在", "data": null, "traceId": "..." }
```

| 错误码 | 含义 | 典型场景 |
|---|---|---|
| 0 | 成功 | — |
| 400/40001 | 参数错误 | 校验失败、缺失必填字段 |
| 401/40101 | 未登录或会话失效 | token 缺失、被 kickout |
| 403/40301 | 无权限 | 非 ADMIN、非歌单所有者、非房主 |
| 404/40401 | 资源不存在 | 歌单/歌曲/房间不存在 |
| 409/40901 | 版本冲突 | 协作编辑 version 不一致 |
| 429/42901 | 限流 | 登录、评论、播放上报等高频接口 |
| 500/50001 | 服务内部错误 | 未捕获异常 |
| 503/50301 | 下游不可用 | Python 引擎、ES、MinIO 异常 |

分页统一请求 `page`（从 1 开始）、`size`（默认 20，最大 100），响应 `records`、`total`、`page`、`size`。

### 2.4 鉴权与请求头

| Header | 说明 |
|---|---|
| `authorization` | `Bearer <JWT>`（前端登录后携带） |
| `X-User-Id` | 网关校验后注入的用户 ID，业务服务只读 |
| `X-Role` | 网关校验后注入的角色（逗号分隔） |
| `X-Internal-Token` | 服务间调用共享密钥，网关剥离外部同名头 |
| `X-Trace-Id` | 链路追踪 ID（可选，Filter 生成/透传） |

- 外部仅可访问 `/api/**` 与 `/ws/**`；`/internal/**` 不配置网关路由。
- 写接口原则上要求登录；管理端接口额外要求 `ADMIN`；乐迷专有操作要求 `FAN` 或 `ADMIN`。

### 2.5 RabbitMQ 事件信封

```json
{
  "messageId": "uuid",
  "routingKey": "behavior.play.recorded",
  "occurredAt": "2026-12-22T12:00:00+08:00",
  "version": 1,
  "data": {}
}
```

- 生产者：事务提交后发送，开启 confirm；发送失败记录日志并重试。
- 消费者：手动 ack；失败重试最多 3 次后进入死信；消费端按业务唯一键或 `messageId` 幂等。

### 2.6 配置与运行

- 每个服务端口见索引表；`spring.application.name` 与服务名一致。
- 数据库连接串只指向自身 schema：`jdbc:mysql://localhost:3306/<service_db>`。
- 本地启动建议：`-Xms96m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`，开发环境可开启 `spring.main.lazy-initialization=true`。
- 基础设施由 `docker-compose` 提供，按 profile 分批启动（MySQL/Redis/Nacos 常驻，ES 仅在搜索联调时启动）。

### 2.7 Dockerfile 放置约定（方式二：每服务模块独立）

每个服务模块根目录放自己的 Dockerfile：

| 工程 | Dockerfile 路径 | 构建上下文 |
|---|---|---|
| Java 13 个服务 | `music-server/<service>/Dockerfile`（如 `music-server/gateway-service/Dockerfile`） | `music-server/` |
| Python 引擎 | `recommend-engine/Dockerfile` | `recommend-engine/` |
| C 端前端 | `music-web/Dockerfile` + `music-web/nginx.conf` | `music-web/` |
| 管理端前端 | `music-admin/Dockerfile` + `music-admin/nginx.conf` | `music-admin/` |

- Java 的构建上下文统一为 `music-server/`（不是模块目录），以便多模块构建引用父 `pom.xml`、`music-common`、`music-api`；每个 Dockerfile 用 `mvn -pl <module> -am -DskipTests package` 只构建自身依赖。
- 所有 Java Dockerfile 结构相同，仅替换模块名、`EXPOSE` 端口和 JAR 路径；模板见总方案 10.1.1 节。
- `music-server/.dockerignore` 排除 `**/target`、`.idea`、`.git`、`*.iml`；前端排除 `node_modules`、`dist`、`.idea`。
- `infra/docker-compose.yml` 只起基础设施；`infra/docker-compose.full.yml` 可选地构建并启动服务与前端（`build.context: ../music-server`，`dockerfile: gateway-service/Dockerfile`）。
- 本机开发仍以 IDE/终端运行 Java/Python 服务为主，Dockerfile 用于容器化部署/演示，不在 16G 本机同时构建全部镜像。

---

## 3. 服务依赖总览

| 服务 | 依赖（同步） | 事件发布 | 事件消费 |
|---|---|---|---|
| gateway-service | Nacos、Redis | — | — |
| auth-service | MySQL、Redis、audit | `audit.log` | — |
| audit-service | MySQL | — | `audit.log` |
| file-service | MySQL、MinIO | — | — |
| notify-service | MySQL、Redis、WS | — | 各类 `notify.*` / 业务通知事件 |
| catalog-service | MySQL、Redis、file、RabbitMQ | `catalog.song.changed`、`audit.log` | — |
| search-service | ES、catalog、playlist | — | `catalog.song.changed`、`playlist.changed` |
| playlist-service | MySQL、Redis、catalog、user | `playlist.changed`、`playlist.collect.changed`、`playlist.collab.invited`、`audit.log` | — |
| behavior-service | MySQL、Redis、recommend | `behavior.play.recorded`、`behavior.favorite.changed`、`behavior.preference.adjusted`、`audit.log` | — |
| recommend-service | MySQL、Redis、recommend-engine、behavior/playlist/catalog | `audit.log` | `behavior.*`、`playlist.*`、`catalog.song.changed` |
| recommend-engine | 无 | — | — |
| social-service | MySQL、Redis、auth | `social.comment.created`、`social.friend.*`、`social.report.*`、`audit.log` | — |
| listen-service | MySQL、Redis、social、behavior | `listen.room.invited`、`listen.room.kicked`、`audit.log` | — |
| stats-service | MySQL、Redis、catalog | `audit.log` | `behavior.play.recorded` |

---

## 4. 建议实施顺序

1. 基础设施（docker-compose）+ 建库建表。
2. `music-common`、`music-api`、gateway-service、auth-service：跑通登录与角色拦截。
3. catalog-service、file-service、search-service、playlist-service：跑通曲库维护、上传、检索、歌单与协作。
4. behavior-service、audit-service、RabbitMQ 事件链路。
5. recommend-service + recommend-engine：画像、推荐、雷达、排除重算、离线评估。
6. stats-service、social-service、notify-service、listen-service。
7. music-web 改造 + music-admin 搭建与全链路联调。
