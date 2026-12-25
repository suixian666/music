# recommend-service 实现方案与设计文档

> 端口：8089 ｜ 独立库：`music_recommend` ｜ 技术：Spring Boot 3 + MyBatis-Plus + Redis + RabbitMQ + OpenFeign
> 定位：推荐编排服务（Java），拥有推荐数据与批次，负责取数、调用 Python 引擎、落库、缓存、定时任务与事件失效

## 1. 服务定位与边界

**负责**

- 对外提供：首页推荐、每日推荐、雷达音乐、偏好画像查询、手动刷新推荐
- 定时生成每日推荐批次（`recommend_batch` / `recommend_item`）
- 通过 Feign 从 behavior / playlist / catalog 拉取有效播放事件、候选歌单与歌曲特征
- 通过 HTTP 调用 Python 引擎 `/engine/profile`、`/engine/recommend`
- 推荐结果落库、推荐理由保存、Redis 缓存与事件驱动失效
- 排除/撤销、收藏、歌单变更、歌曲变更后的批次标脏与按需重算
- 为 behavior-service 提供画像预览接口（排除/撤销对比）

**不负责**

- 不实现算法细节（Python recommend-engine 负责）
- 不拥有播放事件、歌单、歌曲主数据（只通过 Feign 读取）
- 不直接面向网关之外暴露 Python 引擎

**上下游关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 上游 | gateway-service、C 端 | `/api/recommend/**` |
| 上游（内部） | behavior-service | `/internal/recommend/profile/preview` 画像预览 |
| 下游（同步） | recommend-engine | `/engine/profile`、`/engine/recommend`（HTTP） |
| 下游（同步） | behavior / playlist / catalog | `/internal/**` 批量拉取事件、歌单、歌曲特征 |
| 下游（存储） | MySQL `music_recommend`、Redis | 画像、批次、明细；结果缓存 |
| 事件 | RabbitMQ | 消费行为/歌单/歌曲变更事件，失效缓存与标脏 |

![recommend-service 架构与数据流图](./diagrams/10-recommend-service.png)

## 2. 模块结构

```
recommend-service
├── controller
│   ├── RecommendController        home / daily / radar / refresh
│   └── ProfileController          画像与偏好分析数据
├── internal/InternalProfileController   /internal/recommend/profile/preview
├── service
│   ├── RecommendQueryService      读取批次/缓存、实时兜底
│   ├── RecommendBatchService      批次生成、查询、标脏、重算
│   ├── CandidateAssembler         组装画像输入、候选歌单与特征
│   ├── RadarService               雷达音乐贪心选择与重合惩罚
│   ├── ProfileService             画像缓存、查询、预览
│   └── RecommendEventPublisher    审计事件等
├── client
│   ├── EngineClient               RestClient 调用 Python 引擎
│   ├── BehaviorClient / PlaylistClient / CatalogClient  Feign 内部接口
├── mq/RecommendEventConsumer      消费行为/歌单/歌曲事件
├── job/DailyJobScheduler          每日 00:05 生成 DAILY 批次
├── mapper                         user_profile / recommend_batch / recommend_item
├── config                         EngineProperties、RecommendProperties（Nacos 动态刷新）
└── entity / dto
```

| 类 | 职责 |
|---|---|
| `CandidateAssembler` | 分页拉取用户有效事件 → 调引擎构建画像；拉取候选歌单 ID/曲目/歌曲特征；过滤不可用候选 |
| `RecommendBatchService` | 每日批次生成、按需重算、标脏（dirty）、查询结果、过期清理 |
| `RadarService` | 调用引擎返回带 `overlap_penalty` 的结果并按排名落库；或由引擎完成贪心，Java 保存 |
| `ProfileService` | 缓存 `user_profile` 与预览接口，提供 `/api/recommend/profile` 数据 |
| `RecommendEventConsumer` | 监听事件，删除 `cache:profile:{userId}`、`cache:recommend:daily/radar:{userId}:{date}` 并标脏 |

## 3. 接口设计

### 3.1 对外接口

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/recommend/home` | 登录 | 首页推荐（默认 HOME 批次 + 热门兜底，带 reason） |
| GET | `/api/recommend/daily` | 登录 | 每日推荐（当日 DAILY 批次；缺失则触发计算） |
| GET | `/api/recommend/radar` | 登录 | 雷达音乐（含重合惩罚，逐张） |
| GET | `/api/recommend/profile` | 登录 | 偏好画像：曲风/歌手/年代权重、Top 特征 |
| POST | `/api/recommend/refresh` | 登录 | 主动刷新推荐（反馈后触发重算，限频） |

**推荐列表响应（首页/每日/雷达通用）**

```json
{
  "code": 0,
  "data": {
    "type": "DAILY",
    "batchId": 3001,
    "batchDate": "2026-12-22",
    "alpha": 0.6,
    "generatedAt": "2026-12-22T00:05:12+08:00",
    "items": [
      {
        "rank": 1,
        "playlistId": 21,
        "title": "微醺节拍，给耳朵放个假",
        "coverObjectKey": "covers/2026/12/xxx.jpg",
        "creatorId": 1001,
        "songCount": 8,
        "scoreC": 0.82,
        "scoreT": 0.74,
        "baseScore": 0.788,
        "overlapPenalty": 0.0,
        "finalScore": 0.788,
        "reason": { "type": "CONTENT", "feature": "民谣", "text": "最近常听民谣" }
      }
    ],
    "fallback": false
  }
}
```

- `fallback=true` 表示无有效画像/候选不足时返回热门精选（`reason.type=HOT`）。
- 非登录用户不开放推荐接口；新用户未选择偏好时返回热门精选并标示来源。
- `recommend_item` 中只存 `playlistId` 与分数/理由，标题封面由 playlist-service 批量补充（可缓存）。

**雷达音乐**：返回结果中 `overlapPenalty`、`finalScore` 为扣除重合惩罚后的数值；不额外暴露近期已听集合与其他用户信息。

**画像响应（偏好分析）**

```json
{
  "code": 0,
  "data": {
    "userId": 1001,
    "genres": [{ "tagId": 3, "name": "民谣", "weight": 0.45 }],
    "artists": [{ "artistId": 1, "name": "KAIRO", "weight": 0.32 }],
    "eras": [{ "era": "2020s", "weight": 0.55 }],
    "topFeatures": [
      { "kind": "GENRE", "name": "民谣", "weight": 0.45 }
    ],
    "updatedAt": "2026-12-22T00:05:10+08:00"
  }
}
```

### 3.2 内部接口

| 方法 | 路径 | 调用方 | 说明 |
|---|---|---|---|
| POST | `/internal/recommend/profile/preview` | behavior-service | 传入 `userId`、`excludedEventIds`，返回画像摘要（用于排除前后对比） |
| POST | `/internal/recommend/batch/trigger` | 管理端/测试 | 手动触发某用户批次生成（可选） |

```json
// POST /internal/recommend/profile/preview
{ "userId": 1001, "excludedEventIds": [10, 11, 12] }
// 返回
{ "code": 0, "data": { "genres": { "助眠": 0.08, "民谣": 0.45 }, "artists": { "KAIRO": 0.32 }, "eras": { "2020s": 0.5 } } }
```

### 3.3 错误码

| 错误码 | 含义 |
|---|---|
| 40001 | 参数错误 |
| 40101 | 未登录 |
| 40401 | 批次不存在（可触发重算时可转为 200 + fallback） |
| 42901 | 刷新过于频繁（建议 10 次/分钟/用户） |
| 50201 | Python 引擎/下游服务不可用（触发 fallback 或返回已有批次） |
| 50301 | 候选服务超时 |

## 4. 核心流程

### 4.1 每日批次生成（定时任务）

1. Spring Scheduler 按 Nacos 配置的 cron（默认 `0 5 0 * * ?`）触发 `DailyJobScheduler`。
2. 查询活跃用户列表（可由 auth 内部接口分页拉取，或用近期行为用户 + 全量用户分批）。
3. 对每个用户调用 `generateDaily(userId, trigger=SCHEDULE)`：
   a. 调用 behavior 内部接口拉取有效事件（过滤 `exclude_from_recommend=1` 与 `source=FRIEND`，按时间分页，时间窗可配 90 天）。
   b. 调用 catalog 拉取事件涉及歌曲的特征（标签/歌手/年代）。
   c. 调 Python `/engine/profile` 得到画像向量与 Top 特征。
   d. 拉取候选歌单：调用 playlist 内部接口按公开/已发布条件分页获取候选快照（含曲目 ID），通过 catalog 批量取歌曲特征合成歌单特征；过滤私密、下架、OFFLINE、无可播放曲目、被用户屏蔽/不感兴趣的歌单；剔除混合预测等违规。
   e. 调 Python `/engine/recommend`：传入 α、画像、候选歌单、参数；返回 C/T/base/final/reason 排序列表。
   f. 事务写入 `recommend_batch`（`type=DAILY`、`batch_date`、`alpha`、`trigger_type`）与 `recommend_item`（分数、排名、reason_json），并更新/新增 `user_profile`。
   g. 写 Redis 缓存 `cache:recommend:daily:{userId}:{date}`（TTL 到当日结束+缓冲），删除旧批次或保留历史。
4. 单用户失败记录日志不影响其他用户；失败用户名可重试（记录失败日志或由下次请求兜底）。

```java
public void generateDaily(Long userId, String trigger) {
    ProfileReq profileReq = assembler.buildProfileReq(userId);          // Feign: behavior + catalog
    ProfileResp profile = engineClient.profile(profileReq);            // Python /engine/profile
    RankReq rankReq = assembler.buildRankReq(userId, profile, "DAILY");// Feign: playlist + catalog
    if (rankReq.candidates().isEmpty()) { saveFallbackHot(userId); return; }
    RankResp ranked = engineClient.recommend(rankReq);                 // Python /engine/recommend
    recommendBatchService.saveBatch(userId, "DAILY", LocalDate.now(), rankReq.alpha(), trigger, profile, ranked);
}
```

### 4.2 每日推荐查询

1. 校验登录，读 Redis `cache:recommend:daily:{userId}:{today}`。
2. 命中则直接返回；未命中查 `recommend_batch`（`uk(user_id,type,batch_date)`）+ `recommend_item`（按 `rank_no` 排序）。
3. 若不存在或已标记 dirty：
   - 同步计算（首次登录或反馈后重算），计算完成再返回；或返回热门兜底并异步计算（可配置）。
4. 用 playlist 批量接口补全歌单标题、封面、创作者（并做短缓存），组装响应。

### 4.3 雷达音乐（重合惩罚）

1. 读取近期已听歌曲集合：`play_event` 近 N 天（如 7 天，可配）去重的 `song_id` 集合（过滤 FRIEND 与排除事件）。
2. 候选歌单（未被屏蔽、可播、公开已发布）与用户画像、α、β1、β2 一起传给引擎 `/engine/recommend`，`mode=RADAR`。
3. Python 逐张贪心：
   - 计算 `base = αC + (1-α)T` 与与近期已听集合、本批已选歌单曲目并集的重合惩罚；
   - `final = base - β1 * overlapRecent - β2 * overlapBatch`；
   - 选当前 `final` 最大者加入本批，更新已选曲目并集，继续直至满 10 张或候选耗尽。
4. Java 落库 `recommend_batch(type=RADAR)` 与 `recommend_item`，`overlap_penalty`、`final_score` 保存引擎返回值。
5. 写缓存 `cache:recommend:radar:{userId}:{date}`（TTL 当日）；返回结果。
6. 候选不足 10 张时按实际数量返回，不放宽权限凑数。

参数（Nacos 动态配置）：`alpha`（0–1，验证集选择）、`beta1`（近期重合惩罚）、`beta2`（本批重合惩罚）、`recentDays`、`dailyWindowDays`、`maxDailyPerSong`（单日同歌上限）。

### 4.4 事件驱动的缓存失效

`RecommendEventConsumer` 监听：

| 事件 | 处理 |
|---|---|
| `behavior.play.recorded` | 删除 `cache:profile:{userId}`；删除当日 HOME/DAILY 缓存并标记 dirty（不立即重算） |
| `behavior.favorite.changed` | 同上（收藏是强信号） |
| `behavior.preference.adjusted` | 删除画像与推荐缓存；将受影响用户批次标 dirty；可触发同步重算 |
| `playlist.changed` | 删除 `cache:playlist:snapshot:{id}` / 候选快照缓存；全量候选列表缓存失效 |
| `playlist.collect.changed` | 删除画像与推荐缓存（歌单级信号） |
| `catalog.song.changed` | 删除歌曲特征缓存；删除画像/推荐缓存（歌曲标签变化影响内容分） |

- 事件处理幂等：删除缓存天然幂等；dirty 标记用 `recommend_batch` 状态字段或 Redis `dirty:{userId}`。
- 为避免事件风暴，可使用延迟合并（如同用户 30 秒内多次事件只重算一次），每日批次仍以定时任务为主。
- 排除/撤销后 `/api/recommend/refresh` 或下一次请求触发重算；重算前返回现有批次时前端可提示“推荐已根据调整更新”。

### 4.5 排除/撤销与画像预览

- behavior-service 调 `/internal/recommend/profile/preview`：使用指定 `excludedEventIds` 追加过滤后，从 behavior 拉取事件、catalog 拉取特征，调用 Python `/engine/profile` 返回摘要（不落库）。
- 排除/撤销成功后，behavior 发布 `behavior.preference.adjusted`，本服务删除缓存并标脏；用户下一次请求或调用 refresh 时重算。
- 画像计算时过滤规则：`exclude_from_recommend=1` 与 `source=FRIEND` 不参与画像；`source=SEARCH` 只计入内容偏好，不计入歌单交互矩阵（由引擎输入区分）。

### 4.6 降级策略

- Python 引擎不可用：
  - 有已有批次：返回已有批次（`generatedAt` 保持不变）；
  - 无已有批次：返回热门精选（`fallback=true`、`reason.type=HOT`），并记录错误日志/告警。
- behavior/playlist/catalog 内部接口超时：按可用候选降级；没有候选时返回热门。
- 新用户无有效事件：画像为空时直接返回热门精选；前端可引导选择曲风/歌手，后续再个性化。

## 5. 数据库（`music_recommend`）

| 表 | 关键字段 | 索引/约束 |
|---|---|---|
| `user_profile` | user_id(PK)、genre_weights(JSON)、artist_weights(JSON)、era_weights(JSON)、version、updated_at | 主键 user_id |
| `recommend_batch` | id、user_id、type、batch_date、alpha、trigger_type、generated_at | `uk(user_id, type, batch_date)`、`idx_user_type_time` |
| `recommend_item` | id、batch_id、playlist_id、rank_no、score_c、score_t、base_score、overlap_penalty、final_score、reason_json、created_at | `uk(batch_id, playlist_id)`、`idx_batch_rank` |

```sql
CREATE DATABASE IF NOT EXISTS music_recommend DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE music_recommend;

CREATE TABLE user_profile (
  user_id BIGINT PRIMARY KEY,
  genre_weights JSON NULL,
  artist_weights JSON NULL,
  era_weights JSON NULL,
  version INT NOT NULL DEFAULT 0,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户推荐画像';

CREATE TABLE recommend_batch (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  type VARCHAR(20) NOT NULL COMMENT 'DAILY/RADAR/HOME',
  batch_date DATE NOT NULL,
  alpha DECIMAL(5,4) NULL,
  trigger_type VARCHAR(20) NULL COMMENT 'SCHEDULE/FEEDBACK/ADJUST/ON_DEMAND',
  generated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_user_type_date (user_id, type, batch_date),
  KEY idx_user_type_time (user_id, type, generated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='推荐批次';

CREATE TABLE recommend_item (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  batch_id BIGINT NOT NULL,
  playlist_id BIGINT NOT NULL,
  rank_no INT NOT NULL,
  score_c DECIMAL(10,4) NULL,
  score_t DECIMAL(10,4) NULL,
  base_score DECIMAL(10,4) NULL,
  overlap_penalty DECIMAL(10,4) NULL,
  final_score DECIMAL(10,4) NULL,
  reason_json JSON NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_batch_playlist (batch_id, playlist_id),
  KEY idx_batch_rank (batch_id, rank_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='推荐明细';
```

## 6. Python 引擎调用契约（Java 侧关注点）

`EngineClient` 使用 Spring `RestClient`，超时：connect 500ms、read 2s（批量生成可放宽至 5s），失败按降级策略处理；请求头带 `X-Internal-Token`。

**画像请求（摘要）**

```json
POST {engine.base-url}/engine/profile
{
  "userId": 1001,
  "now": "2026-12-22T00:05:00+08:00",
  "events": [
    { "eventNo": "e1", "songId": 101, "playlistId": 21, "source": "USER",
      "playedSec": 42, "durationSec": 68, "startedAt": "2026-12-20T10:00:00+08:00" }
  ],
  "songs": [
    { "songId": 101, "genres": ["民谣"], "artistIds": [1], "releaseYear": 2024 }
  ],
  "params": { "decayDays": 30, "favoriteWeight": 3.0, "maxDailyPerSong": 3 }
}
```

**排序请求（摘要）**

```json
POST {engine.base-url}/engine/recommend
{
  "userId": 1001, "mode": "DAILY",
  "profile": { "genres": { "3": 0.45 }, "artists": { "1": 0.32 }, "eras": { "2020s": 0.55 }, "topFeatures": [] },
  "candidates": [
    { "playlistId": 21, "songIds": [8, 2, 9, 4],
      "features": { "songs": [
        { "songId": 8, "genres": ["民谣"], "artistIds": [1], "releaseYear": 2024 }
      ] } }
  ],
  "recentSongIds": [101, 205],
  "params": { "alpha": 0.6, "beta1": 0.2, "beta2": 0.1, "topN": 10 }
}
```

**排序响应（摘要）**

```json
{
  "items": [
    { "playlistId": 21, "rank": 1, "scoreC": 0.82, "scoreT": 0.74,
      "baseScore": 0.788, "overlapPenalty": 0.02, "finalScore": 0.768,
      "reason": { "type": "CONTENT", "feature": "民谣", "text": "最近常听民谣" } }
  ]
}
```

## 7. 配置（Nacos 动态配置）

```yaml
server:
  port: 8089
spring:
  application:
    name: recommend-service
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/music_recommend?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
    username: root
    password: ${MYSQL_PASSWORD}
  data:
    redis:
      host: 127.0.0.1
      port: 6379
  rabbitmq:
    host: 127.0.0.1
    port: 5672
    username: guest
    password: guest
music:
  internal-token: ${INTERNAL_TOKEN}
  engine:
    base-url: http://127.0.0.1:8090
    connect-timeout-ms: 500
    read-timeout-ms: 3000
  recommend:
    alpha: 0.6
    beta1: 0.2
    beta2: 0.1
    daily-cron: "0 5 0 * * ?"
    recent-days: 7
    event-window-days: 90
    max-daily-per-song: 3
    favorite-weight: 3.0
    decay-days: 30
    top-n: 10
    cache-ttl-minutes: 1440
```

关键参数通过 Nacos 配置中心动态刷新（`@RefreshScope` 或配置类绑定）；调整 α、β 等无需重启。

## 8. 缓存设计（Redis）

| Key | 内容 | TTL / 失效 |
|---|---|---|
| `cache:profile:{userId}` | 用户画像摘要/向量 | 6 小时；行为/排除/收藏事件删除 |
| `cache:recommend:daily:{userId}:{date}` | 当日每日推荐响应 | 到当日 23:59 + 10 分钟；事件删除 |
| `cache:recommend:radar:{userId}:{date}` | 当日雷达结果 | 同上 |
| `cache:recommend:home:{userId}` | 首页推荐结果 | 30 分钟；事件删除 |
| `cache:catalog:features:{songId}` | 歌曲特征缓存（Feign 结果） | 30 分钟；catalog 事件删除 |
| `cache:playlist:snapshot:{playlistId}` | 歌单快照（曲目+特征） | 10 分钟；playlist 事件删除 |
| `dirty:recommend:{userId}` | 批次标脏标记 | 重算后删除，TTL 1 天 |

## 9. 权限、事务与关键约束

1. 推荐接口需登录；所有跨服务读取必须加 `X-Internal-Token`。
2. 推荐服务是 `music_recommend` 库唯一写入方；Python 引擎不写库。
3. 候选过滤必须严格：私密、草稿、OFFLINE、被屏蔽、无可播放曲目的歌单不得进入推荐结果；候选不足 10 张时不凑数。
4. 排除与 `source=FRIEND` 事件不参与主动偏好证据；统计时长不受排除影响。
5. 批次与明细在同一事务落库：先插入 batch 获得 id，再批量插入 items；重算时覆盖/更新当日批次，保留历史日期批次。
6. 推荐理由（`reason_json`）不能包含其他用户身份或听歌记录。
7. 定时任务要考虑幂等：同用户同日 DAILY 批次唯一键约束，重复执行覆盖更新。

## 10. 测试要点

| 场景 | 预期 |
|---|---|
| 新用户无行为访问每日推荐 | 返回热门精选 `fallback=true`，理由为热门 |
| 有行为用户每日推荐 | 生成/读取当日 DAILY 批次，按排名返回 10 张以内 |
| 热门排序与内容推荐候选 | 内容服务异常时按降级策略返回 |
| 同一用户同日重复触发任务 | 不产生重复批次（唯一键幂等覆盖） |
| 排除记录后划线再查推荐 | 排除事件不再影响画像（前后画像变化），缓存失效重算 |
| 收藏歌单/歌曲 | 画像与推荐缓存删除 |
| 歌单下架/私密/草稿 | 不进入候选与结果 |
| 雷达音乐 | 结果包含 `overlap_penalty`，与近期/本批重合高的歌单被降权 |
| Python 引擎不可用 | 有旧批次返回旧批次；无则热门兜底并记录日志 |
| 非登录访问推荐接口 | 401 |
| 刷新接口高频调用 | 42901 |

## 11. 启动与协作

- 依赖：MySQL、Redis、RabbitMQ、recommend-engine（8090）、behavior/playlist/catalog（Feign）。
- 启动顺序：基础设施 → behavior/playlist/catalog → recommend-engine → recommend-service。
- 本地启动参数：`-Xms128m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`。
- 联调顺序建议：先 GET 热门兜底 → 内容画像 + 内容排序 → 协同过滤 → 雷达惩罚 → 排除/撤销 → 离线评估脚本。
