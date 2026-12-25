# stats-service 实现方案与设计文档

> 端口：8093 ｜ 独立库：`music_stats` ｜ 技术：Spring Boot 3 + RabbitMQ 消费 + MyBatis-Plus + Redis
> 定位：听歌数据统计中心，消费播放事件构建聚合读模型，支撑时长、偏好分析、偏好演变与年度总结

## 1. 服务定位与边界

**负责**

- 消费 `behavior.play.recorded` 事件，按 `eventNo` 幂等累计统计
- 维护 5 张聚合表：`user_song_stat`、`user_daily_stat`、`user_month_tag_stat`、`user_month_artist_stat`、`yearly_summary`
- 提供总览（时长/播放次数）、偏好分析（曲风/年代/歌手）、偏好演变（按月）、年度音乐总结接口
- 从 catalog-service 查询歌曲标签/歌手/年代等元数据并缓存
- 统计口径：**包含所有有效播放**，不因“不用于推荐”排除或来源 FRIEND 而扣减

**不负责**

- 不消费/修改原始 `play_event`（behavior-service 拥有）
- 不负责推荐排序与画像权重（recommend-service 负责）；但可提供统计展示给偏好分析页面
- 不负责年度总结之外的运营数据看板（管理端可按需调用）

**上下游关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 上游 | gateway-service、C 端 | `/api/stats/**` |
| 事件源 | behavior-service | `behavior.play.recorded` |
| 下游（Feign） | catalog-service | 歌曲标签、歌手、发行年代 |
| 存储 | MySQL `music_stats`、Redis | 聚合表；查询缓存 |
| 下游（可选） | 管理端 | 统计接口复用 |

![stats-service 架构与数据流图](./diagrams/14-stats-service.png)

## 2. 模块结构

```
stats-service
├── controller/StatsController            总览、偏好、演变、年度接口
├── mq/PlayEventConsumer                  监听 behavior.play.recorded
├── mq/PlayEventAggregateHandler          幂等累计（日/歌曲/月/标签/歌手）
├── service
│   ├── StatsQueryService                 查询与缓存
│   ├── DailyStatService / SongStatService
│   ├── MonthlyStatService
│   ├── YearlySummaryService
│   └── SongMetaService                   元数据缓存（标签/歌手/年代）
├── mapper                               5 张统计表 Mapper
├── feign/CatalogClient                  歌曲元数据内部接口
├── config/RabbitConfig、CacheConfig
└── entity / dto
```

| 类 | 职责 |
|---|---|
| `PlayEventConsumer` | 手动 ack 消费 `behavior.play.recorded`，字段校验后调用聚合 |
| `PlayEventAggregateHandler` | 幂等判断 → 更新歌曲/日/月标签/月歌手统计 |
| `SongMetaService` | 按 `songId` 查询并缓存歌曲标签、歌手、年代；缺失时跳过对应维度或重试 |
| `YearlySummaryService` | 按年聚合生成年度总结；懒生成 + 缓存 |

## 3. 接口设计

所有接口需登录，只返回当前用户自己的统计数据。

| 方法 | 路径 | 参数 | 说明 |
|---|---|---|---|
| GET | `/api/stats/overview` | `range=7d/30d/all` | 总听歌时长、播放次数、日均时长、最近听歌时间 |
| GET | `/api/stats/preference` | `range=30d/90d/all` | 曲风、年代、歌手分布（Top N） |
| GET | `/api/stats/evolution` | `months=12` | 按月偏好演变（标签/歌手权重） |
| GET | `/api/stats/yearly/{year}` | — | 年度音乐总结 |
| GET | `/api/stats/summary` | — | 首页统计摘要（总时长、总次数、收藏数等，可选） |
| POST | `/internal/stats/replay` | 内部管理 | 可选：重放事件重建聚合（排障用） |

**总览响应**

```json
{
  "code": 0,
  "data": {
    "range": "30d",
    "totalListenSec": 183420,
    "totalPlayCount": 512,
    "dailyAvgSec": 6114,
    "distinctSongCount": 86,
    "lastPlayedAt": "2026-12-22T11:40:00+08:00"
  }
}
```

**偏好分析响应**

```json
{
  "code": 0,
  "data": {
    "range": "30d",
    "genres": [
      { "tagId": 3, "name": "民谣", "weight": 46200, "ratio": 0.34 },
      { "tagId": 7, "name": "节奏布鲁斯", "weight": 38100, "ratio": 0.28 }
    ],
    "eras": [
      { "era": "2020s", "weight": 0.55 },
      { "era": "2010s", "weight": 0.22 }
    ],
    "artists": [
      { "artistId": 1, "name": "KAIRO", "listenSec": 23800, "playCount": 62, "ratio": 0.13 }
    ]
  }
}
```

**偏好演变响应**

```json
{
  "code": 0,
  "data": {
    "months": [
      {
        "statMonth": "2026-11",
        "listenSec": 52000,
        "topGenres": [{ "tagId": 3, "name": "民谣", "weight": 18000 }],
        "topArtists": [{ "artistId": 1, "name": "KAIRO", "listenSec": 8200 }]
      }
    ]
  }
}
```

**年度总结响应**

```json
{
  "code": 0,
  "data": {
    "year": 2026,
    "totalListenSec": 942000,
    "totalPlayCount": 2460,
    "topGenres": [{ "tagId": 3, "name": "民谣", "weight": 280000 }],
    "topArtists": [{ "artistId": 1, "name": "KAIRO", "listenSec": 82000 }],
    "topSongs": [
      { "songId": 101, "title": "日光回声", "artistNames": "KAIRO", "listenSec": 6800, "playCount": 112 }
    ],
    "generatedAt": "2026-12-22T12:00:00+08:00"
  }
}
```

### 3.1 错误码

| 错误码 | 含义 |
|---|---|
| 40001 | 参数错误（range/months 非法） |
| 40101 | 未登录 |
| 40401 | 年度数据不存在（无播放记录时返回空结构而非报错，按约定） |
| 50201 | catalog-service 元数据不可用（降级：只返回已有维度或延迟补全） |

## 4. 核心流程

### 4.1 事件消费与幂等

1. `PlayEventConsumer` 消费 `behavior.play.recorded`，解析信封与 `data`。
2. 校验字段：`eventNo`、`userId`、`songId`、`playedSec >= 0`、`startedAt`；无效消息 ack 并记录警告。
3. 幂等：使用 Redis `SETNX stats:event:{eventNo}`（TTL 7 天）或本地消费日志表/唯一键；若已处理直接 ack。
   - 注意：同一 `eventNo` 在 behavior 侧可能多次更新上报（`playedSec` 增大），需要传播的是**最终有效值**；为简化：事件每次上报都可能携带最新 `playedSec`，统计端按 `eventNo` 记录已计入秒数，增量 = `newPlayedSec - recordedPlayedSec`（若 ≤0 跳过），以此兼容同事件更新。
   - 推荐实现：在 `music_stats.consumed_event` 表记录 `event_no` 与 `last_played_sec`（唯一键 `event_no`），事务内更新增量。该表可视为消费幂等辅助表；若严格按 5 张表则可用 Redis + 近似增量，但为避免重算偏差，建议加此辅助表（可命名为消费日志）。
4. 更新统计（单事务）：
   - `user_song_stat`：`listen_sec += deltaSec`、`play_count += (首次计入 ? 1 : 0)`、`last_played_at = max`
   - `user_daily_stat`：按 `startedAt` 的日期累计 `listen_sec`、`play_count`
   - `user_month_tag_stat`：查询歌曲标签（`SongMetaService`），对每个 `GENRE/LANGUAGE/SCENE` 标签累计 `weight += deltaSec`
   - `user_month_artist_stat`：按歌曲歌手（多歌手均分 `deltaSec`）累计 `listen_sec`、`play_count`
5. ack 成功；异常重试 3 次后进死信队列，记录错误日志。

> 统计口径：`exclude_from_recommend` 不影响统计；`source=FRIEND` 的播放事件同样累计（对应用户的有效听歌时长）。

```java
@RabbitListener(queues = "stats.play.queue")
public void onPlayEvent(Message message, Channel channel,
                        @Header(AmqpHeaders.DELIVERY_TAG) long tag) throws IOException {
    try {
        PlayEventEnvelope env = objectMapper.readValue(message.getBody(), PlayEventEnvelope.class);
        aggregateHandler.handle(env.getData());
        channel.basicAck(tag, false);
    } catch (Exception e) {
        log.error("play event 统计消费失败", e);
        channel.basicNack(tag, false, true);
    }
}

@Transactional(rollbackFor = Exception.class)
public void handle(PlayRecordedData d) {
    int delta = consumedEventMapper.upsertAndGetDelta(d.getEventNo(), d.getPlayedSec());
    if (delta <= 0) return; // 重复/更小的上报，不重复累计
    LocalDate date = d.getStartedAt().toLocalDate();
    String month = YearMonth.from(d.getStartedAt()).toString(); // YYYY-MM
    songStatMapper.add(d.getUserId(), d.getSongId(), delta, d.getStartedAt());
    dailyStatMapper.add(d.getUserId(), date, delta);
    SongMeta meta = songMetaService.get(d.getSongId()); // Feign + 缓存，缺失返回 null
    if (meta != null) {
        monthlyTagStatMapper.addWeights(d.getUserId(), month, meta.tags(), delta);
        monthlyArtistStatMapper.add(d.getUserId(), month, meta.artistIds(), delta);
    }
    cacheEvictor.evictUserStats(d.getUserId()); // 删除总览/偏好/演变缓存
}
```

### 4.2 歌曲元数据缓存

- `SongMeta`：`songId`、`tags`（`GENRE/LANGUAGE/SCENE` 的 `tagId`、`name`）、`artistIds`、`artistNames`、`releaseYear`。
- 获取顺序：Redis `cache:catalog:meta:{songId}` → 未命中调用 catalog-service `/internal/catalog/songs/batch` → 写缓存（TTL 1 小时）。
- catalog 不可用：本轮消费中缺失标签/歌手维度时仍写入歌曲/日统计；可将需补算的 `eventNo` 记录到重试队列/日志，或通过重放任务补齐（毕设阶段可接受少维度，不阻塞主统计）。
- 标签改名/歌曲元数据变更：可通过定时任务或 `catalog.song.changed` 事件失效缓存（可选消费）。后续重建月统计可用重放接口。

### 4.3 查询与缓存

- 总览：按 `user_daily_stat` 聚合 range 内时长/次数；`range=all` 直接汇总 `user_daily_stat`。
- 偏好分析：读取 `user_month_tag_stat` / `user_month_artist_stat` 按 range 覆盖的月份聚合，取 Top N；曲风比例 `ratio = 某标签 weight / 总 weight`。
- 偏好演变：按 `stat_month` 升序读取月度统计，返回每月 Top 标签/歌手。
- 年度总结：
  - 优先读 `yearly_summary`（按 `user_id + year`）；
  - 不存在时按年聚合 `user_song_stat` / `user_daily_stat` / `user_month_*`（注意 `user_song_stat` 无年份维度，年度 Top 歌曲需有按年数据或在生成时从事件重放；建议按年度总结生成时从 behavior 内部接口拉取该年有效事件或维护按年歌曲统计；简化：`yearly_summary` 在年末/首次访问时异步生成，数据源可以是 `user_song_stat` 与事件接口）；
  - 生成后写 `yearly_summary` 并缓存。
- 查询结果用 Redis 缓存：`cache:stats:overview:{userId}:{range}`（TTL 10 分钟）、`cache:stats:preference:{userId}:{range}`、`cache:stats:evolution:{userId}:{months}`、`cache:stats:yearly:{userId}:{year}`（TTL 1 小时）；事件累计后删除用户相关缓存（按前缀删除或版本号 key：`cache:stats:version:{userId}` 自增，查询 key 带版本号）。

### 4.4 年度总结生成建议

- 触发：用户访问 `GET /api/stats/yearly/{year}` 时若不存在则生成；或每年 1 月 1 日定时任务批量生成上一年。
- 数据源：
  - 总时长/次数：`user_daily_stat` 按年范围汇总；
  - Top 曲风/歌手：`user_month_tag_stat`、`user_month_artist_stat` 按年月份汇总；
  - Top 歌曲：从 behavior-service 内部接口按时间范围拉取该年有效事件聚合，或维护一张 `user_year_song_stat`（可选扩展表）；毕设实现可用 behavior 事件接口聚合。
- 结果写 `yearly_summary`（幂等 upsert），然后缓存；无数据时也可生成空总结（总时长 0）。

## 5. 数据模型（`music_stats`）

| 表 | 关键字段 | 约束/索引 |
|---|---|---|
| `user_song_stat` | id、user_id、song_id、listen_sec、play_count、last_played_at | `uk(user_id, song_id)`、`idx(user_id, last_played_at)` |
| `user_daily_stat` | id、user_id、stat_date、listen_sec、play_count | `uk(user_id, stat_date)` |
| `user_month_tag_stat` | id、user_id、stat_month、tag_type、tag_id、weight | `uk(user_id, stat_month, tag_type, tag_id)` |
| `user_month_artist_stat` | id、user_id、stat_month、artist_id、listen_sec、play_count | `uk(user_id, stat_month, artist_id)` |
| `yearly_summary` | id、user_id、year、total_listen_sec、total_play_count、top_genre、top_artist、top_song、generated_at | `uk(user_id, year)` |
| `consumed_event`（幂等辅助） | id、event_no、last_played_sec、user_id、created_at、updated_at | `uk(event_no)` |

```sql
CREATE DATABASE IF NOT EXISTS music_stats DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE music_stats;

CREATE TABLE user_daily_stat (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  stat_date DATE NOT NULL,
  listen_sec INT NOT NULL DEFAULT 0,
  play_count INT NOT NULL DEFAULT 0,
  UNIQUE KEY uk_user_date (user_id, stat_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户日统计';

CREATE TABLE user_song_stat (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  song_id BIGINT NOT NULL,
  listen_sec INT NOT NULL DEFAULT 0,
  play_count INT NOT NULL DEFAULT 0,
  last_played_at DATETIME NULL,
  UNIQUE KEY uk_user_song (user_id, song_id),
  KEY idx_user_last (user_id, last_played_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户歌曲累计统计';

CREATE TABLE user_month_tag_stat (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  stat_month CHAR(7) NOT NULL,
  tag_type VARCHAR(20) NOT NULL,
  tag_id BIGINT NOT NULL,
  weight DECIMAL(12,4) NOT NULL DEFAULT 0,
  UNIQUE KEY uk_user_month_tag (user_id, stat_month, tag_type, tag_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户月度标签统计';

CREATE TABLE user_month_artist_stat (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  stat_month CHAR(7) NOT NULL,
  artist_id BIGINT NOT NULL,
  listen_sec INT NOT NULL DEFAULT 0,
  play_count INT NOT NULL DEFAULT 0,
  UNIQUE KEY uk_user_month_artist (user_id, stat_month, artist_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户月度歌手统计';

CREATE TABLE yearly_summary (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  year SMALLINT NOT NULL,
  total_listen_sec INT NOT NULL DEFAULT 0,
  total_play_count INT NOT NULL DEFAULT 0,
  top_genre JSON NULL,
  top_artist JSON NULL,
  top_song JSON NULL,
  generated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_user_year (user_id, year)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='年度音乐总结';

CREATE TABLE consumed_event (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  event_no VARCHAR(64) NOT NULL,
  user_id BIGINT NOT NULL,
  last_played_sec INT NOT NULL DEFAULT 0,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_event_no (event_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='消费幂等辅助表';
```

> 总方案中的 `music_stats` 为 5 张业务表；`consumed_event` 属于消费幂等辅助表，不计入业务表数量，可在说明书中标注为技术辅助表。

## 6. 缓存与事件

### 6.1 消费的事件

| routing key | 来源 | 说明 |
|---|---|---|
| `behavior.play.recorded` | behavior-service | 有效播放事件；按 `eventNo` 与 `playedSec` 增量累计 |

> 若需统计收藏数等其他指标，可扩展消费 `behavior.favorite.changed`，当前接口总览的 `favoriteCount` 可由前端调用其他服务或后续扩展。

### 6.2 Redis

| Key | 用途 | TTL/失效 |
|---|---|---|
| `cache:stats:overview:{userId}:{range}` | 总览结果 | 10 分钟；事件累计后删除/版本递增 |
| `cache:stats:preference:{userId}:{range}` | 偏好分析 | 10 分钟 |
| `cache:stats:evolution:{userId}:{months}` | 偏好演变 | 10 分钟 |
| `cache:stats:yearly:{userId}:{year}` | 年度总结 | 1 小时 |
| `cache:catalog:meta:{songId}` | 歌曲元数据（标签/歌手/年代） | 1 小时；catalog 变更可失效 |
| `stats:event:{eventNo}` | 可选 Redis 幂等辅助（DB 为准） | 7 天 |

## 7. 配置示例

```yaml
server:
  port: 8093
spring:
  application:
    name: stats-service
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/music_stats?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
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
    listener:
      simple:
        acknowledge-mode: manual
        retry:
          enabled: true
          max-attempts: 3
music:
  internal-token: ${INTERNAL_TOKEN}
  stats:
    cache-ttl-minutes: 10
    yearly-top-n: 10
```

## 8. 权限、事务与关键约束

1. 所有统计 API 只允许查询当前登录用户自身数据，不接受前端传 `userId`（或强制覆盖为当前用户）。
2. 消费幂等：以 `event_no` 唯一键 + `last_played_sec` 增量计算，避免重复消费导致时长翻倍。
3. 统计口径：被排除推荐的事件、`source=FRIEND` 的记录都计入听歌统计；不得因“不用于推荐”扣减统计。
4. 单个事件累计的多次表更新必须在同一事务中完成；失败回滚整体重试，避免日/歌曲统计不一致。
5. 元数据缺失时不能让消费无限失败；记录缺失维度并继续统计时长/次数，后续可通过重放修正。
6. 查询缓存以版本号或事件驱动失效，避免用户刚听完歌看到旧数据。

## 9. 测试要点

| 场景 | 预期 |
|---|---|
| 消费一条播放事件 | `user_song_stat`、`user_daily_stat`、月标签/歌手统计正确增加 |
| 同一 `eventNo` 重复投递且 `playedSec` 相同 | 不重复累计 |
| 同一 `eventNo` 后续上报更大 `playedSec` | 只累计增量 |
| 播放事件中 `source=FRIEND` | 计入统计时长（不被过滤） |
| 被排除推荐的播放事件 | 仍计入统计 |
| 歌曲无标签/歌手元数据 | 时长/播放次数仍累计；标签/歌手维度跳过并记录 |
| 多歌手歌曲 | 歌手统计按均分或不重复累计（实现约定一致） |
| 总览/偏好/演变查询 | 返回结构与数值正确，支持 range/months 参数 |
| 年度总结首次访问 | 生成并落库 `yearly_summary`，再次访问命中缓存 |
| 无任何播放记录的新用户查询 | 返回 0/空数组，不 404/500 |
| 查询他人数据 | 只能查到自己的数据 |
| 消费异常 | 重试后进死信，不丢事件、不写半截统计 |

## 10. 启动与协作

- 依赖：MySQL、Redis、RabbitMQ、behavior-service（事件源）、catalog-service（元数据）。
- 测试数据准备：可用脚本批量插入播放事件并触发 MQ 消费，验证统计结果；也可通过内部重放接口补数据。
- 本地启动：`-Xms96m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`。
