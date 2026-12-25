# listen-service 实现方案与设计文档

> 端口：8092 ｜ 独立库：`music_listen` ｜ 技术：Spring Boot 3 + WebSocket/STOMP 或原生 + Redis + RabbitMQ
> 定位：一起听实时服务，负责房间管理、好友邀请、播放状态同步、聊天、房主踢人与断线重连

## 1. 服务定位与边界

**负责**

- 一起听房间创建、加入、查询、关闭；房间号生成
- 邀请好友加入房间（邀请记录 + 通知事件）
- 房间状态维护：当前歌曲、播放状态、进度、`state_version`、服务端时间
- WebSocket `/ws/listen`：播放状态实时广播、聊天消息、踢人通知、心跳
- 聊天消息落库与按房间分发（`seq` 原子递增）
- 房主权限校验；房主踢出成员并禁止重新加入
- 成员听歌时长结算：切歌/暂停/离房时调用 behavior-service 写入 `source=FRIEND` 播放事件
- 断线重连状态恢复（先拉快照再收增量）

**不负责**

- 不存歌曲元数据/音频（catalog/file 服务）
- 不存歌单（playlist-service，关联 `playlistId`）
- 不管理好友关系（social-service 提供内部接口）
- 不做系统登录与强制下线（JWT/auth-service）；房主踢人仅是房间业务

**上下游关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 上游 | gateway-service（HTTP + `/ws/listen`）、C 端 | `/api/rooms/**`、WebSocket |
| 事前校验 | social-service | 邀请对象是否为好友 |
| 下游 | MySQL `music_listen`、Redis | 房间/成员/消息/邀请；快照/在线/被踢/seq |
| 事件 | RabbitMQ | `listen.room.invited`、`listen.room.kicked` → notify-service |
| 内部调用 | behavior-service | 写入 FRIEND 播放事件 |

![listen-service 架构与数据流图](./diagrams/13-listen-service.png)

## 2. 模块结构

```
listen-service
├── controller/RoomController             创建/列表/详情/状态快照/邀请
├── ws
│   ├── ListenWebSocketHandler            /ws/listen 握手、消息分发
│   ├── ListenSessionRegistry             roomId -> Set<session>、userId -> session
│   └── HeartbeatHandler                  心跳超时清理
├── service
│   ├── RoomService                       房间创建/加入/关闭/成员管理
│   ├── RoomStateService                  状态变更、state_version、DB/Redis 同步
│   ├── ChatService                       消息校验、seq、落库
│   ├── InviteService                     邀请好友、接受/拒绝
│   ├── KickService                       校验房主、踢人、禁止重加
│   ├── ListenTimeSettlementService       结算 FRIEND 听歌时长
│   └── RoomEventPublisher                发布通知/审计事件
├── internal/InternalRoomController       /internal/rooms/{id}/state
├── mapper                                listen_room / room_member / room_message / room_invite
├── feign/SocialClient / BehaviorClient
├── config/WebSocketConfig、RedisConfig
└── entity / dto / enums
```

| 类 | 职责 |
|---|---|
| `RoomService` | 创建房间（房间号唯一）、加入校验（ACTIVE、非 KICKED、是否需要邀请/好友）、离开、关闭 |
| `RoomStateService` | 更新 DB 与 Redis 快照，`state_version` 原子递增，向成员广播 `STATE` |
| `KickService` | 校验操作者是 `HOST`；置成员 `KICKED`，写被踢集合，广播 `ROOM_KICKED`，关闭目标会话 |
| `ListenSessionRegistry` | 内存 + Redis 在线集合维护；单实例用本地 Map，多实例可扩展 Redis Pub/Sub 广播 |
| `ListenTimeSettlementService` | 记录每位成员当前歌曲开始时间与已累计秒数，在状态切换/离开时上报 behavior |

## 3. 接口设计

### 3.1 HTTP 接口

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| POST | `/api/rooms` | 登录 | 创建房间：`{ playlistId?, name? }`，返回 `roomId`、`roomNo` |
| GET | `/api/rooms/{id}` | 登录 | 房间详情（成员、当前歌曲、状态快照） |
| GET | `/api/rooms/by-no/{roomNo}` | 登录 | 按房间号查询（用于加入前确认） |
| POST | `/api/rooms/{id}/join` | 登录 | 加入房间（校验好友/邀请/被踢） |
| POST | `/api/rooms/{id}/leave` | 成员 | 离开房间（房主离开时关闭房间或转移房主） |
| POST | `/api/rooms/{id}/close` | 房主 | 关闭房间（通知所有成员） |
| POST | `/api/rooms/{id}/invites` | 房主 | 邀请好友：`{ inviteeIds: [1002,1003] }` |
| GET | `/api/rooms/{id}/invites` | 房主 | 查看邀请记录 |
| POST | `/api/rooms/invites/{inviteId}/accept` | 被邀请人 | 接受邀请（加入房间） |
| POST | `/api/rooms/invites/{inviteId}/reject` | 被邀请人 | 拒绝邀请 |
| GET | `/api/rooms/{id}/state` | 成员 | 获取最新房间状态快照（重连恢复用） |
| GET | `/api/rooms/{id}/messages` | 成员 | 分页查聊天历史（按 `seq`） |
| GET | `/api/rooms/mine` | 登录 | 我参与/创建的进行中房间（可选） |

**创建房间响应**

```json
{
  "code": 0, "data": {
    "roomId": 12, "roomNo": "8F3K2A", "ownerId": 1001, "playlistId": 21,
    "currentSongId": null, "playStatus": "PAUSED", "positionSec": 0,
    "stateVersion": 0, "status": "ACTIVE", "createdAt": "2026-12-22T12:00:00+08:00"
  }
}
```

**房间状态快照**（`GET /api/rooms/{id}/state`，成员有效）

```json
{
  "code": 0, "data": {
    "roomId": 12, "roomNo": "8F3K2A", "ownerId": 1001,
    "currentSongId": 8, "playStatus": "PLAYING", "positionSec": 32,
    "stateVersion": 15, "serverTime": "2026-12-22T12:10:00.123+08:00",
    "members": [
      { "userId": 1001, "nickname": "九霖", "role": "HOST", "online": true },
      { "userId": 1002, "nickname": "阿泽", "role": "MEMBER", "online": true }
    ],
    "updatedAt": "2026-12-22T12:10:00+08:00"
  }
}
```

**邀请响应**：`{ inviteId, roomId, inviteeId, status: "PENDING" }`，同时发布通知事件。

### 3.2 内部接口（`/internal/rooms/**`）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/internal/rooms/{id}/state` | 房间状态快照（供调试/其他服务） |
| POST | `/internal/rooms/{id}/members/online` | 可选：上报在线状态 |

### 3.3 错误码

| 错误码 | 含义 |
|---|---|
| 40001 | 参数错误 |
| 40301 | 非房主/非房间成员/邀请非好友 |
| 40401 | 房间、邀请不存在 |
| 40901 | 房间已关闭、已在房间、重复邀请 |
| 40302 | 你已被房主移出该房间 |

## 4. WebSocket 设计（`/ws/listen`）

### 4.1 连接与订阅

- 地址：`ws://localhost:8080/ws/listen?roomId=12&token={jwt}`，由网关转发到 listen-service。
- 握手：校验 token 获取 `userId`；查询 `room_member` 必须 `JOINED`（或房主本身）；已 `KICKED` 拒绝握手。
- 连接建立后注册到 `ListenSessionRegistry`，更新 Redis `listen:room:{roomId}:online`；发送一条 `ROOM_JOINED`（含当前快照）给新连接。
- 心跳：客户端每 25s 发送 `{"type":"PING"}`，服务端回 `{"type":"PONG"}`；90s 无心跳则关闭并标记离线（成员状态保留 `JOINED`，可重连）。

### 4.2 客户端 → 服务端消息

| type | 字段 | 权限 | 说明 |
|---|---|---|---|
| `PLAY` | `songId?` | 房主 | 播放当前/指定歌曲，状态 `PLAYING` |
| `PAUSE` | — | 房主 | 暂停，保存当前位置与 `updated_at` |
| `SEEK` | `positionSec` | 房主 | 拖动进度 |
| `NEXT` | `songId` | 房主 | 切换歌曲（从歌单队列或指定歌曲） |
| `KICK` | `targetUserId` | 房主 | 踢出成员 |
| `CHAT` | `content` | 成员 | 发送聊天消息（1–500 字） |
| `PING` | — | 成员 | 心跳 |

```json
{ "type": "SEEK", "positionSec": 42 }
{ "type": "CHAT", "content": "这段前奏好好听" }
{ "type": "KICK", "targetUserId": 1002 }
```

非房主发送 `PLAY/PAUSE/SEEK/NEXT/KICK` 返回错误消息 `{"type":"ERROR","code":40301,"message":"仅房主可操作"}`，不改变状态。

### 4.3 服务端 → 客户端消息

**状态广播 `STATE`**（包含新连接首次同步）

```json
{
  "type": "STATE",
  "stateVersion": 16,
  "songId": 8,
  "playStatus": "PLAYING",
  "positionSec": 42,
  "serverTime": "2026-12-22T12:10:05.500+08:00",
  "updatedBy": 1001
}
```

客户端处理规则：

- 仅接受 `stateVersion` **大于**本地记录的状态；旧序号/重复消息忽略。
- `playStatus=PLAYING`：根据 `serverTime` 与本地时钟差估算当前进度：`estimated = positionSec + (localNow - serverTime)`（时钟偏差大时以服务端时间差为准/周期校准）。
- `playStatus=PAUSED`：直接使用 `positionSec`，不自行推进。
- 断线重连：先 `GET /api/rooms/{id}/state` 获取快照，再建立 WS 连接并接收后续增量状态；重连期间消息丢失由新快照兜底。

**聊天广播 `CHAT`**

```json
{
  "type": "CHAT",
  "seq": 205,
  "roomId": 12,
  "userId": 1002,
  "nickname": "阿泽",
  "content": "这段前奏好好听",
  "serverTime": "2026-12-22T12:10:08.200+08:00"
}
```

**系统消息 `SYSTEM` / `ERROR` / `ROOM_KICKED` / `ROOM_CLOSED`**

```json
{ "type": "SYSTEM", "content": "阿泽 加入了房间", "serverTime": "..." }
{ "type": "ERROR", "code": 40301, "message": "仅房主可操作" }
{ "type": "ROOM_KICKED", "roomId": 12, "reason": "被房主移出房间", "serverTime": "..." }
{ "type": "ROOM_CLOSED", "roomId": 12, "reason": "房主已关闭房间", "serverTime": "..." }
```

成员收到 `ROOM_KICKED` 后立即断开连接、停止接收消息；后续尝试加入返回 40302。

### 4.4 广播范围与隔离

- 房间状态、聊天、系统消息只广播给该房间 `JOINED` 且在线会话；非成员无法订阅。
- 用户断开连接时从在线集合移除，但不从 `room_member` 删除（保持成员资格，允许重连）。
- 房主退出/关闭房间：`listen_room.status=CLOSED`，向所有成员广播 `ROOM_CLOSED`，关闭房间内所有会话。

## 5. 核心流程

### 5.1 创建房间

1. 校验登录；若指定 `playlistId`，调用 playlist 内部接口校验歌单存在且当前用户可见（可选）。
2. 生成唯一 `room_no`（如 6 位大写字母+数字，唯一索引重试）。
3. 事务插入 `listen_room`（`owner_id`、`playlist_id`、`play_status=PAUSED`、`position_sec=0`、`state_version=0`、`status=ACTIVE`）与 `room_member`（`role=HOST`, `status=JOINED`）。
4. 写 Redis 房间快照 `listen:room:{roomId}`；返回房间信息。

### 5.2 邀请好友

1. 校验操作者是房主（`room_member.role=HOST` 且 `room_id` 匹配）。
2. 对每个 `inviteeId`：调用 social-service `/internal/social/friends/check` 校验与房主是好友；不能邀请自己；已是成员或已有 PENDING 邀请则跳过/返回提示。
3. 写入 `room_invite(PENDING)`，发布 `listen.room.invited`（含 `roomId`、`roomNo`、`inviterId`、`inviteeId`、`inviteId`）→ notify-service 推送。
4. 被邀请人同意：校验为被邀请人且 `PENDING`，更新为 `ACCEPTED`，调用加入逻辑；拒绝则更新 `REJECTED`。
5. 加入校验：房间 `ACTIVE`、无 `room_member KICKED` 记录；若是被邀请或已是好友按业务规则允许；写入/更新 `room_member(JOINED)` 并广播 `SYSTEM` 成员加入消息。

### 5.3 播放状态同步

1. 房主发送 `PLAY/PAUSE/SEEK/NEXT`。
2. `ListenWebSocketHandler` 解析消息，校验发送者 `userId` 是否为该房间 `HOST` 且 `JOINED`。
3. `RoomStateService` 校验参数（`songId` 属于房间歌单或合法歌曲；`positionSec` 非负且不超时长）。
4. 更新 DB（或先更新后异步持久化）：
   - `current_song_id`、`play_status`、`position_sec`、`updated_at=NOW()`；
   - `state_version = state_version + 1`（原子 SQL 或 Redis INCR 后回写）；获取最新版本。
5. 更新 Redis `listen:room:{roomId}` 快照（hash：songId、playStatus、positionSec、stateVersion、serverTime、updatedAt）。
6. 广播 `STATE`（含 `stateVersion`、`serverTime`）给房间成员。
7. **听歌时长结算**：若本次操作为 `PAUSE` / `SEEK` / `NEXT` / 离开 / 关闭，`ListenTimeSettlementService` 计算各成员在当前歌曲上的有效收听秒数（从上次状态变更到当前时间，播放中才累计），调用 behavior-service `/internal/behavior/play-events/friend` 写入 `source=FRIEND` 事件（同一歌曲播放会话生成唯一 `eventNo`，重连/重复结算幂等）；`SEEK` 前后按区间累计有效时长（跳过区间不计时）。

```java
public StateResp applyHostAction(Long roomId, Long userId, HostAction action) {
    ListenRoom room = roomMapper.selectById(roomId);
    RoomMember member = memberMapper.find(roomId, userId);
    if (room == null || !"ACTIVE".equals(room.getStatus())) throw new BizException(40901, "房间不存在或已关闭");
    if (member == null || !"JOINED".equals(member.getStatus())) throw new BizException(40301, "非房间成员");
    if (!"HOST".equals(member.getRole())) throw new BizException(40301, "仅房主可操作");

    settlementService.settleBeforeChange(room, userId); // 结算此前播放时长 -> FRIEND 事件
    roomMapper.updateState(roomId, action.toState(), action.positionSec(), action.songId());
    int newVersion = roomMapper.bumpVersion(roomId);   // UPDATE ... SET state_version = state_version + 1
    StateResp resp = StateResp.of(roomId, action, newVersion, Instant.now());
    redisSnapshotService.save(resp);
    broadcaster.broadcast(roomId, resp);                // {type:"STATE", ...}
    return resp;
}
```

### 5.4 聊天

1. 客户端发送 `{"type":"CHAT","content":"..."}`。
2. 服务端校验连接已加入房间、内容去空白后 1–500 字（超长/空拒绝并返回 ERROR）。
3. `seq` 由 Redis `INCR listen:room:{roomId}:seq` 生成（原子递增，初始化为 0 或 DB 最大 seq）。
4. 写入 `room_message`（`type=CHAT`、`user_id`、`content`、`seq`、`created_at`）。
5. 从 auth-service 缓存/Feign 取昵称（缓存）组装 `CHAT` 消息，广播给房间成员。
6. 成员可通过 `GET /api/rooms/{id}/messages?afterSeq=` 拉取历史或补齐遗漏消息（重连可选）。

### 5.5 房主踢人

1. 房主发送 `KICK targetUserId` 或调用 HTTP 接口（可提供）。
2. 校验操作者是房主、目标是房间成员且不是房主本人。
3. 事务：更新 `room_member.status=KICKED`、`kicked_by`、`kicked_at=NOW()`。
4. 写 Redis 被踢集合 `SADD listen:room:{roomId}:kicked {targetUserId}`（同步持久化到 DB 状态，Redis 用于快速拒绝）。
5. 广播 `ROOM_KICKED` 给目标成员，并关闭其房间 WebSocket 会话（从注册表移除）。
6. 发布 `listen.room.kicked` 事件 → notify-service 通知被踢用户（可选）。
7. 目标用户后续 `join` 或握手时检查 `room_member.status=KICKED`（或 Redis 集合），返回 40302。

> 说明：这是房间业务层的踢人，不影响被踢用户的登录态与其他房间。

### 5.6 断线重连与多实例说明

- 单实例部署（本机 16G 方案）：WebSocket 会话保存在本地 `ConcurrentHashMap`，广播在本机完成。
- 若后续多实例：使用 Redis Pub/Sub（或 RabbitMQ fanout）广播房间消息，所有实例订阅并推送给本地连接；状态仍以 MySQL/Redis 快照为准。
- 客户端重连流程：`GET /api/rooms/{id}/state` → 更新本地版本与状态 → 重新连接 `/ws/listen?roomId=&token=` → 忽略 `stateVersion <= 本地版本` 的消息。
- 心跳超时只移除在线会话，不改变成员状态；房间超过配置时长（如 24h）无活动可由定时任务关闭。

## 6. 数据模型（`music_listen`）

| 表 | 关键字段 | 约束/索引 |
|---|---|---|
| `listen_room` | id、room_no、owner_id、playlist_id、current_song_id、play_status、position_sec、state_version、status、created_at、updated_at | `uk_room_no(room_no)`、`idx_owner` |
| `room_member` | id、room_id、user_id、role、status、kicked_by、kicked_at、joined_at、left_at | `uk(room_id,user_id)`、`idx_user` |
| `room_message` | id、room_id、user_id、type、content、seq、created_at | `idx(room_id,seq)` |
| `room_invite` | id、room_id、inviter_id、invitee_id、status、created_at、responded_at | `uk(room_id,invitee_id)`、`idx(invitee_id,status)` |

```sql
CREATE DATABASE IF NOT EXISTS music_listen DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE music_listen;

CREATE TABLE listen_room (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  room_no CHAR(8) NOT NULL,
  owner_id BIGINT NOT NULL,
  playlist_id BIGINT NULL,
  current_song_id BIGINT NULL,
  play_status VARCHAR(20) NOT NULL DEFAULT 'PAUSED' COMMENT 'PLAYING/PAUSED',
  position_sec INT NOT NULL DEFAULT 0,
  state_version INT NOT NULL DEFAULT 0,
  status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/CLOSED',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_room_no (room_no),
  KEY idx_owner (owner_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='一起听房间';

CREATE TABLE room_member (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  room_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  role VARCHAR(20) NOT NULL DEFAULT 'MEMBER' COMMENT 'HOST/MEMBER',
  status VARCHAR(20) NOT NULL DEFAULT 'JOINED' COMMENT 'JOINED/LEFT/KICKED',
  kicked_by BIGINT NULL,
  kicked_at DATETIME NULL,
  joined_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  left_at DATETIME NULL,
  UNIQUE KEY uk_room_user (room_id, user_id),
  KEY idx_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='房间成员';

CREATE TABLE room_message (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  room_id BIGINT NOT NULL,
  user_id BIGINT NULL,
  type VARCHAR(20) NOT NULL DEFAULT 'CHAT' COMMENT 'CHAT/SYSTEM',
  content VARCHAR(1000) NOT NULL,
  seq INT NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_room_seq (room_id, seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='房间消息';

CREATE TABLE room_invite (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  room_id BIGINT NOT NULL,
  inviter_id BIGINT NOT NULL,
  invitee_id BIGINT NOT NULL,
  status VARCHAR(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/ACCEPTED/REJECTED/EXPIRED',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  responded_at DATETIME NULL,
  UNIQUE KEY uk_room_invitee (room_id, invitee_id),
  KEY idx_invitee_status (invitee_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='房间邀请';
```

## 7. Redis 与事件

### 7.1 Redis

| Key | 类型 | 用途 | 过期/维护 |
|---|---|---|---|
| `listen:room:{roomId}` | hash | 房间状态快照（songId/playStatus/positionSec/stateVersion/serverTime/updatedAt） | 更新即写；关闭时删除/保留短时 |
| `listen:room:{roomId}:online` | set | 在线用户 ID 集合 | 连接加入/断开维护 |
| `listen:room:{roomId}:kicked` | set | 被踢用户 ID 集合 | 与 DB 状态同步；房间关闭清理 |
| `listen:room:{roomId}:seq` | string | 聊天消息序号自增 | 房间创建时初始化（DB 最大 seq） |
| `listen:room:{roomId}:settlement` | hash | 各成员当前歌曲累计有效秒数（结算用） | 结算后清理/累加 |

### 7.2 发布事件

| routing key | 触发 | data 字段 | 消费方 |
|---|---|---|---|
| `listen.room.invited` | 房主邀请 | inviteId、roomId、roomNo、inviterId、inviteeId、playlistTitle? | notify |
| `listen.room.kicked` | 房主踢人 | roomId、roomNo、ownerId、targetUserId | notify |
| `audit.log` | 管理端/敏感操作（可选） | 操作人、动作、对象 | audit |

## 8. 配置示例

```yaml
server:
  port: 8092
spring:
  application:
    name: listen-service
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/music_listen?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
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
  listen:
    heartbeat-timeout-seconds: 90
    idle-room-close-hours: 24
    max-members: 20
    max-message-length: 500
```

## 9. 权限、安全与关键约束

1. **房主唯一控制权**：只有 `role=HOST` 且 `JOINED` 的成员能执行 `PLAY/PAUSE/SEEK/NEXT/KICK`，服务端必须逐次校验，不能信任前端。
2. **房间访问控制**：只有 `room_member.status=JOINED` 的成员可建立 WS、接收广播、发送聊天、拉取历史；被踢成员禁止重连/重新加入。
3. **状态单调性**：`state_version` 只在状态变更时原子递增；客户端忽略旧版本消息；重连先拉快照。
4. **踢人与系统下线分离**：房主踢人不涉及登录态，不注销用户令牌。
5. **聊天内容**：长度限制、纯文本；不进行敏感词过滤时可配合举报（social-service 可扩展举报聊天？当前举报范围不含聊天，聊天存在 `room_message` 可按需清理）；操作日志不存聊天正文。
6. **听歌时长准确性**：服务端按状态变化结算有效播放秒数，不直接信任客户端上报的进度；`source=FRIEND` 仅由内部接口写入 behavior-service。
7. **输入安全**：`songId`、`positionSec`、`targetUserId` 等均校验合法性；禁止向非房间成员广播。
8. **资源清理**：房间关闭时关闭所有会话、标记成员 `LEFT`、清理 Redis 快照/在线/seq；定时任务关闭超时空闲房间。

## 10. 测试要点

| 场景 | 预期 |
|---|---|
| 创建房间 | 返回唯一 `roomNo`，房主为 HOST，状态 ACTIVE |
| 邀请非好友 | 40301 |
| 被邀请人接受邀请并加入 | 写 `room_member JOINED`，WS 连接成功，收到成员加入系统消息 |
| 非房主发送 PLAY/PAUSE/SEEK/NEXT | 返回 ERROR 40301，状态不变 |
| 房主 PLAY / PAUSE / SEEK / NEXT | `stateVersion` 递增，所有在线成员收到 STATE；暂停时位置固定 |
| 新成员连接/重连 | 先拉 `/state` 快照再收增量；忽略旧 `stateVersion` 消息 |
| 播放中成员断线重连 | 按 `serverTime` 估算进度一致，不重复播放/跳变 |
| 聊天发送 | 落库 `room_message`，`seq` 连续递增；仅房间成员收到 |
| 非成员读取历史/发送聊天 | 40301 |
| 房主踢人 | 成员 `status=KICKED`，目标收到 `ROOM_KICKED` 并断开；重新加入返回 40302 |
| 被踢用户系统登录态 | 仍然有效（可访问其他接口） |
| 切歌/暂停/关闭房间后的行为事件 | behavior 收到 FRIEND 播放事件（roomId 正确、时长合理） |
| 房主关闭房间 | 广播 `ROOM_CLOSED`，所有会话关闭，房间状态 CLOSED |
| 将消息序号 msgId 重复消费 | 不产生重复聊天记录 |

## 11. 启动与协作

- 依赖：MySQL、Redis、RabbitMQ、social-service（好友校验）、behavior-service（FRIEND 事件）、playlist/catalog（可选校验歌曲与歌单）。
- 网关需配置 `/ws/listen/**` → `lb:ws://listen-service` 与 `/api/rooms/**` 路由。
- 本地联调建议用两个浏览器窗口（两个账号）验证同步、聊天、踢人、断线重连。
- 本地启动：`-Xms128m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`。
