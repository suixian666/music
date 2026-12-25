# behavior-service 实现方案与设计文档

> 端口：8088 ｜ 独立库：`music_behavior` ｜ 技术：Spring Boot 3 + MyBatis-Plus + Redis + RabbitMQ
> 定位：听歌行为中心，负责播放事件上报去重、收藏歌曲、反馈、历史记录排除与撤销

## 1. 服务定位与边界

**负责**

- 播放事件上报与幂等去重（`event_no` 唯一）
- 有效播放秒数记录、来源校验（USER / FRIEND / SEARCH / RECOMMEND）
- 播放历史、最近播放查询
- 收藏歌曲（`favorite`）与取消收藏
- 用户反馈（不感兴趣、屏蔽歌单/歌曲）
- 历史记录“不用于推荐”排除、撤销，保存前后画像快照
- 发布领域事件驱动统计、推荐、审计

**不负责**

- 不计算最终推荐列表（recommend-service 负责）
- 不维护统计聚合表（stats-service 消费事件构建）
- 不存歌曲元数据（catalog-service）
- 不存歌单（playlist-service）；不记录一起听房间状态（listen-service）

**上下游关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 上游 | gateway-service、C 端、music-web 播放器 | `/api/behavior/**` |
| 上游（内部） | listen-service | 房间内 FRIEND 播放事件写入 |
| 下游（内部） | recommend-service | 排除/撤销时获取画像预览 |
| 下游 | MySQL `music_behavior`、Redis、RabbitMQ | 数据、去重、事件 |

![behavior-service 架构与数据流图](./diagrams/09-behavior-service.png)

## 2. 模块结构

```
behavior-service
├── controller
│   ├── PlayEventController           播放上报、历史、最近播放
│   ├── FavoriteController            收藏歌曲
│   ├── FeedbackController            不感兴趣、屏蔽
│   └── ExclusionController           历史排除、撤销、调整记录
├── internal/InternalBehaviorController  /internal/behavior/**
├── service
│   ├── PlayEventService              event_no 幂等、时长校验、来源校验
│   ├── FavoriteService               收藏歌曲
│   ├── FeedbackService               反馈
│   ├── PreferenceAdjustmentService   排除/撤销、画像快照
│   └── BehaviorEventPublisher        发布行为事件与审计事件
├── mapper                            play_event / favorite / user_feedback / preference_adjustment
├── feign/RecommendClient             画像预览（失败容错）
└── entity / dto / config
```

| 类 | 职责 |
|---|---|
| `PlayEventService` | 按 `event_no` 插入或更新 `played_sec`；校验 `duration_sec` 与 `source` |
| `PreferenceAdjustmentService` | 找出一段事件 → 标记排除 → 调 recommend 获取前后画像 → 落 `preference_adjustment` → 发事件 |
| `InternalBehaviorController` | 给推荐/统计提供按用户、时间范围的有效事件批量查询 |
| `BehaviorEventPublisher` | 事务提交后发 `behavior.play.recorded`、`favorite.changed`、`preference.adjusted` |

## 3. 接口设计

### 3.1 C 端接口

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| POST | `/api/behavior/play-events` | 登录 | 播放事件上报（幂等） |
| GET | `/api/behavior/history` | 登录 | 播放历史分页；支持时间范围、关键词 |
| GET | `/api/behavior/recent` | 登录 | 最近播放（按最近 `started_at` 去重，默认 20 首） |
| GET | `/api/behavior/favorites` | 登录 | 收藏歌曲列表 |
| POST | `/api/behavior/favorites` | 登录 | 收藏歌曲 `{ "songId": 101 }` |
| DELETE | `/api/behavior/favorites/{songId}` | 登录 | 取消收藏 |
| POST | `/api/behavior/feedback` | 登录 | 反馈：`targetType`（PLAYLIST/SONG）、`targetId`、`type`（NOT_INTERESTED/BLOCK） |
| DELETE | `/api/behavior/feedback` | 登录 | 取消反馈（可选） |
| POST | `/api/behavior/exclusions` | 登录 | 选择播放记录排除：`{ "eventIds": [10,11,12] }` 或时间区间 |
| POST | `/api/behavior/exclusions/{id}/undo` | 登录 | 撤销某次排除 |
| GET | `/api/behavior/exclusions` | 登录 | 查询排除记录（含前后画像对比） |

**播放事件上报**

```json
// POST /api/behavior/play-events
{
  "eventNo": "7f4c2a6e-xxxx",
  "songId": 101,
  "playlistId": 21,
  "roomId": null,
  "source": "USER",
  "playedSec": 42,
  "durationSec": 68,
  "startedAt": "2026-12-22T12:00:00+08:00"
}
```

```json
{ "code": 0, "message": "ok", "data": { "eventNo": "7f4c2a6e-xxxx", "playedSec": 42 } }
```

规则：

- 同一 `eventNo` 重复上报使用 `INSERT ... ON DUPLICATE KEY UPDATE played_sec = GREATEST(played_sec, VALUES(played_sec))`（或先查后更新），保证幂等。
- `playedSec` 上限为 `min(playedSec, durationSec)`，不能为负；客户端分片上报时取最大值而不是累加，避免重复累计。
- `source=FRIEND` 由服务端内部调用写入（见 3.2），普通用户接口强制覆盖为 `USER`/`SEARCH`/`RECOMMEND` 之一（由服务端校验允许值）。
- 播放事件是“播放行为事实”，暂停、拖动跳过区间不计入有效时长由前端计算并上报。

**历史排除请求**

```json
// 方式一：指定事件
{ "eventIds": [10, 11, 12] }
// 方式二：按时间范围（服务端解析为该用户的事件列表，最多 500 条）
{ "startTime": "2026-12-21T22:00:00+08:00", "endTime": "2026-12-22T06:00:00+08:00" }
```

响应：

```json
{
  "code": 0, "data": {
    "adjustmentId": 5,
    "excludedCount": 3,
    "beforeProfile": { "genres": { "助眠": 0.62, "民谣": 0.18 } },
    "afterProfile": { "genres": { "民谣": 0.45, "助眠": 0.10 } }
  }
}
```

### 3.2 内部接口（`/internal/behavior/**`）

| 方法 | 路径 | 调用方 | 说明 |
|---|---|---|---|
| POST | `/internal/behavior/play-events/friend` | listen-service | 写入 `source=FRIEND` 播放事件（带 `roomId`） |
| POST | `/internal/behavior/events/valid` | recommend-service | 按用户查询有效事件（过滤排除与 FRIEND，分页/游标） |
| POST | `/internal/behavior/events/range` | recommend-service | 按用户 + 时间范围获取事件（用于画像预览） |
| GET | `/internal/behavior/stats/listen-summary` | 可选 | 用户有效听歌时长汇总（推荐/统计调试用） |

> 推荐服务计算画像时以本接口为事件源，不直接读 `music_behavior` 库。

### 3.3 错误码

| 错误码 | 含义 |
|---|---|
| 40001 | 参数错误（缺 eventNo、songId、时间格式错误） |
| 40002 | `playedSec` 超过 `durationSec` 或为负 |
| 40003 | `source` 非法 |
| 40101 | 未登录 |
| 40401 | 事件/排除记录不存在或不属于当前用户 |
| 42201 | 歌曲不存在（批量校验依赖 catalog） |

## 4. 核心流程

### 4.1 播放事件上报（幂等）

1. 网关校验登录，服务端从 `X-User-Id` 获取用户 ID。
2. 校验参数：`eventNo` 非空、UUID/长度限制、`songId` > 0、`playedSec >= 0`、`startedAt` 合理（不晚于当前时间太多）。
3. `source` 校验：用户接口允许 `USER`、`SEARCH`、`RECOMMEND`；`FRIEND` 仅内部接口。
4. 写入 `play_event`：
   - 不存在则插入，`created_at=NOW()`；
   - 存在（同 `event_no`）则更新 `played_sec = max(旧值, 新值)`、`updated_at=NOW()`，不重复累计。
5. 写成功后发布 `behavior.play.recorded` 事件（带 `eventNo`、`userId`、`songId`、`playlistId`、`roomId`、`source`、`playedSec`、`durationSec`、`startedAt`）。
6. 返回最新 `playedSec`。重复上报不会导致统计或推荐重复累计（下游按 `eventNo` 幂等）。

```java
@Transactional(rollbackFor = Exception.class)
public PlayEventResp report(PlayEventReq req, Long userId, String sourceForced) {
    validate(req);
    if (playEventMapper.existsByEventNo(req.eventNo())) {
        playEventMapper.updatePlayedSecMax(req.eventNo(), Math.min(req.playedSec(), req.durationSec()));
    } else {
        playEventMapper.insert(req.toEntity(userId, sourceForced));
    }
    int played = playEventMapper.selectPlayedSec(req.eventNo());
    eventPublisher.publishPlayRecorded(req, userId, sourceForced, played); // afterCommit
    return new PlayEventResp(req.eventNo(), played);
}
```

### 4.2 有效播放时长口径

- 前端播放器统计“实际播放经过的音频秒数”（不含暂停、拖动跳过的区间），定时（如每 15 秒）或暂停/切歌/离页时上报当前累计值。
- 同一 `eventNo` 对应一次播放会话，后续上报只覆盖为更大值，不累加：`played_sec = max(old, new)`。
- 完整播放（`playedSec >= 0.9 * durationSec`）权重更高；收藏歌曲单独加权（由推荐画像计算时处理）。
- 一旦事件被排除（`exclude_from_recommend=1`），推荐不再使用该事件，但统计时长仍包含。

### 4.3 收藏歌曲

1. 校验登录与 `songId`。
2. 插入 `favorite`（`uk(user_id, song_id)`）：已存在则幂等返回成功；不存在则插入。
3. 取消收藏删除记录。
4. 事务提交后发布 `behavior.favorite.changed`（`userId`、`songId`、`favorite=true/false`）。
5. 推荐服务将该信号作为强正向偏好（用于画像与候选加分）。

### 4.4 历史排除与撤销

**排除：**

1. 校验登录，根据 `eventIds` 或时间范围查询当前用户的可排除事件（仅 `user_id` 本人，未排除的）。
2. 若指定了 `eventIds`，校验所有事件都属于当前用户，避免越权排除他人记录。
3. 调用 recommend-service 内部接口获取调整前画像快照（传入 `excludedEventIds=[]`），失败时置为 null 记录日志，不阻塞排除。
4. 事务内更新这些事件 `exclude_from_recommend=1`、`excluded_at=NOW()`。
5. 再次调用 recommend 获取调整后画像（传入本次排除的 eventIds 或等待其按最新排除计算），失败则为 null。
6. 插入 `preference_adjustment`：`user_id`、`event_ids`、`before_profile`、`after_profile`、`undone=0`。
7. 事务提交后发布 `behavior.preference.adjusted`（`userId`、`adjustmentId`、`exclude=true`）。
8. 返回 `adjustmentId`、排除条数、前后画像（供前端对比曲风占比）。

**撤销：**

1. 查询 `preference_adjustment`，校验归属当前用户且 `undone=0`。
2. 事务内将该记录关联的 `event_ids` 恢复 `exclude_from_recommend=0`、`excluded_at=NULL`，并置 `undone=1`、`undone_at=NOW()`。
3. 发布 `behavior.preference.adjusted`（`userId`、`adjustmentId`、`exclude=false`）。
4. 推荐服务收到后删除画像与推荐缓存，按需重算；统计时长不因排除/撤销而变化。

### 4.5 推荐服务画像预览接口（协作说明）

behavior-service 通过 Feign 调用 recommend-service 的内部接口：

```json
POST /internal/recommend/profile/preview
{ "userId": 1001, "excludedEventIds": [10, 11, 12] }
```

返回曲风/歌手/年代权重摘要用于 `before_profile`/`after_profile`。若接口超时或失败，记录警告并允许 `before_profile`/`after_profile` 为空；前端仍可看到排除记录与撤销按钮。

## 5. 数据模型（`music_behavior`）

| 表 | 关键字段 | 索引/约束 |
|---|---|---|
| `play_event` | id、event_no、user_id、song_id、playlist_id、room_id、source、played_sec、duration_sec、started_at、exclude_from_recommend、excluded_at、created_at、updated_at | `uk(event_no)`、`idx(user_id, started_at)`、`idx(user_id, song_id, started_at)`、`idx(playlist_id)` |
| `favorite` | id、user_id、song_id、created_at | `uk(user_id, song_id)` |
| `user_feedback` | id、user_id、target_type、target_id、type、created_at | `uk(user_id, target_type, target_id)` |
| `preference_adjustment` | id、user_id、event_ids、before_profile、after_profile、undone、created_at、undone_at | `idx(user_id, created_at)` |

```sql
CREATE DATABASE IF NOT EXISTS music_behavior DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE music_behavior;

CREATE TABLE play_event (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  event_no VARCHAR(64) NOT NULL,
  user_id BIGINT NOT NULL,
  song_id BIGINT NOT NULL,
  playlist_id BIGINT NULL,
  room_id BIGINT NULL,
  source VARCHAR(20) NOT NULL COMMENT 'USER/FRIEND/SEARCH/RECOMMEND',
  played_sec INT NOT NULL DEFAULT 0,
  duration_sec INT NOT NULL DEFAULT 0,
  started_at DATETIME NOT NULL,
  exclude_from_recommend TINYINT NOT NULL DEFAULT 0,
  excluded_at DATETIME NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_event_no (event_no),
  KEY idx_user_time (user_id, started_at),
  KEY idx_user_song_time (user_id, song_id, started_at),
  KEY idx_playlist (playlist_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='播放事件';

CREATE TABLE favorite (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  song_id BIGINT NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_user_song (user_id, song_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='收藏歌曲';

CREATE TABLE preference_adjustment (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  event_ids JSON NOT NULL,
  before_profile JSON NULL,
  after_profile JSON NULL,
  undone TINYINT NOT NULL DEFAULT 0,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  undone_at DATETIME NULL,
  KEY idx_user_time (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='偏好调整记录';
```

## 6. 缓存、事件与配置

### 6.1 Redis

| Key | 用途 | TTL |
|---|---|---|
| `behavior:limit:play:{userId}` | 播放上报限流辅助（也可由网关限流） | 1 分钟 |
| `behavior:event:tmp:{eventNo}` | 高频重复上报短路（可选，最终以 DB 唯一键为准） | 5 分钟 |

### 6.2 发布事件

| routing key | 触发 | data 关键字段 | 消费方 |
|---|---|---|---|
| `behavior.play.recorded` | 播放事件写入/更新后 | eventNo、userId、songId、playlistId、roomId、source、playedSec、durationSec、startedAt | stats、recommend |
| `behavior.favorite.changed` | 收藏/取消收藏 | userId、songId、favorite、occurredAt | recommend |
| `behavior.preference.adjusted` | 排除/撤销 | userId、adjustmentId、exclude、eventIds | recommend |
| `audit.log` | 管理端或敏感操作 | 操作人、动作、对象 | audit |

```json
{
  "messageId": "a1b2c3d4-uuid", "routingKey": "behavior.play.recorded",
  "occurredAt": "2026-12-22T12:00:00+08:00", "version": 1,
  "data": {
    "eventNo": "7f4c2a6e-xxxx", "userId": 1001, "songId": 101, "playlistId": 21,
    "roomId": null, "source": "USER", "playedSec": 42, "durationSec": 68,
    "startedAt": "2026-12-22T12:00:00+08:00"
  }
}
```

### 6.3 配置示例

```yaml
server:
  port: 8088
spring:
  application:
    name: behavior-service
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/music_behavior?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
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
  jackson:
    time-zone: Asia/Shanghai
music:
  internal-token: ${INTERNAL_TOKEN}
```

## 7. 权限、事务与关键约束

- 所有查询/写接口只能操作当前登录用户自己的数据；`eventIds` 与 `adjustmentId` 必须校验归属。
- `event_no` 唯一索引保证幂等；同一事件重复上报取最大 `played_sec`，不累加。
- 排除只改 `exclude_from_recommend`，不删除历史记录；统计口径仍包含被排除事件。
- `source=FRIEND` 仅内部接口可写，内部接口校验 `X-Internal-Token`。
- 排除/撤销操作和 `preference_adjustment` 在同一事务内完成；事件在提交后发送。
- 画像预览失败不阻塞排除主流程，记录日志，`before/after_profile` 允许为空。

## 8. 测试要点

| 场景 | 预期 |
|---|---|
| 正常上报一次播放事件 | 新增记录，发布 `behavior.play.recorded` |
| 同一 `eventNo` 重复上报更大 `playedSec` | 更新为较大值，不产生重复记录 |
| 同一 `eventNo` 上报更小 `playedSec` | 保持原值，不减少 |
| `playedSec > durationSec` | 40002 或自动截断（按实现约定） |
| 客户端伪造 `source=FRIEND` | 被拒绝或强制改为合法来源 |
| 上报/查询他人事件 ID | 40401/40301 |
| 排除 3 条记录 | 3 条事件 `exclude_from_recommend=1`，adjustment 记录保存 |
| 撤销排除 | 恢复为 0，undone=1，发布撤销事件 |
| recommend-service 不可用 | 排除仍成功，前后画像可为空 |
| 收藏/重复收藏/取消收藏 | `favorite` 唯一键幂等，正确发布事件 |

## 9. 启动与协作

- 依赖：MySQL、Redis、RabbitMQ；排除时的画像预览依赖 recommend-service（可失败降级）。
- 事件下游：stats-service（时长、偏好统计）、recommend-service（画像与推荐失效）。
- 一起听 `FRIEND` 播放事件由 listen-service 在切歌/暂停/离房时通过内部接口结算写入。
- 本地启动：`-Xms96m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`。
