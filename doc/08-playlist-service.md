# playlist-service 实现方案与设计文档

> 端口：8086 ｜ 独立库：`music_playlist` ｜ 技术：Spring Boot 3 + MyBatis-Plus + Redis/Redisson + RabbitMQ
> 定位：歌单中心，负责歌单 CRUD、发布分享、协作编辑与版本控制、歌单收藏

## 1. 服务定位与边界

**负责**

- 歌单创建、编辑、删除（逻辑）、发布/下架、私密/公开
- 歌单曲目管理、曲序调整
- 协作成员邀请、撤销、成员资格校验
- 协作提交的乐观锁版本控制（`version`）与冲突返回
- 歌单收藏/取消收藏、收藏计数
- 发布歌单变更事件（供搜索、推荐、通知、审计使用）
- 对外提供歌单详情、曲目快照、内部批量查询

**不负责**

- 不存歌曲元数据（catalog-service 负责，通过 Feign）
- 不存音频文件（file-service 负责）
- 不做歌单推荐计算（recommend-service 负责）
- 不做评论/点赞（social-service 负责）

**上下游关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 上游 | gateway-service、C 端、管理端 | `/api/playlists/**`、`/api/admin/playlists/**` |
| 上游（内部） | recommend、search、behavior、listen 等 | 歌单快照、校验可见性 |
| 下游 | MySQL `music_playlist`、Redis、catalog-service、user(auth) | 数据、缓存/锁、歌曲与用户信息 |
| 消息 | RabbitMQ | `playlist.changed`、`playlist.collect.changed`、`playlist.collab.invited`、`audit.log` |

![playlist-service 架构与数据流图](./diagrams/08-playlist-service.png)

## 2. 模块结构

```
playlist-service
├── controller
│   ├── PlaylistController            歌单 CRUD、发布、曲目、曲序
│   ├── CollaboratorController        邀请、撤销、成员列表
│   └── AdminPlaylistController       管理端上下架、推荐位管理
├── internal/InternalPlaylistController  /internal/playlists/**
├── service
│   ├── PlaylistService               歌单主流程、状态流转
│   ├── PlaylistSongService           曲目增删、排序、事务
│   ├── CollaboratorService           邀请、撤销、成员资格
│   ├── CollectService                收藏、计数、首次收藏
│   └── PlaylistEventPublisher        发布领域事件与审计事件
├── mapper                            playlist / playlist_song / collaborator / collect
├── feign/CatalogClient / AuthClient
├── config/CacheConfig（Redisson 锁）
└── entity / dto
```

| 类 | 职责 |
|---|---|
| `PlaylistService` | 创建/编辑/发布/下架；校验所有者；维护 `version` |
| `PlaylistSongService` | 同一事务内完成曲目增删与 `position` 重排；校验歌曲存在 |
| `CollaboratorService` | 邀请写入/更新协作者；撤销置 `REVOKED`；提交时资格校验 |
| `CollectService` | `playlist_collect` 唯一键插入/删除；`collect_count` 原子更新 |
| `PlaylistEventPublisher` | 事务提交后发送 MQ 事件（歌单变更、收藏、协作邀请、审计） |

## 3. 接口设计

### 3.1 C 端接口

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/playlists` | 公开 | 分页查询公开歌单；支持分类、关键词、热门/最新排序 |
| GET | `/api/playlists/{id}` | 公开/登录 | 歌单详情 + 曲目列表；私密歌单仅所有者/协作者可见 |
| POST | `/api/playlists` | 登录 | 创建歌单（默认 DRAFT + PRIVATE） |
| PUT | `/api/playlists/{id}` | 所有者/协作者 | 编辑标题、描述、封面、可见性；携带 `version` |
| DELETE | `/api/playlists/{id}` | 所有者 | 逻辑删除或置 OFFLINE |
| POST | `/api/playlists/{id}/publish` | 所有者（FAN/ADMIN 可发布公开） | 发布歌单，`visibility=PUBLIC`、`status=PUBLISHED` |
| POST | `/api/playlists/{id}/songs` | 所有者/协作者 | 添加曲目（单个/批量） |
| DELETE | `/api/playlists/{id}/songs/{songId}` | 所有者/协作者 | 移除曲目 |
| PUT | `/api/playlists/{id}/songs/order` | 所有者/协作者 | 提交完整曲序（含 `version`） |
| POST | `/api/playlists/{id}/collaborators` | 所有者 | 邀请协作者（按 userId 或昵称/账号） |
| DELETE | `/api/playlists/{id}/collaborators/{userId}` | 所有者 | 撤销协作者（`status=REVOKED`） |
| GET | `/api/playlists/{id}/collaborators` | 所有者/成员 | 查看成员列表 |
| POST | `/api/playlists/{id}/collect` | 登录 | 收藏歌单 |
| DELETE | `/api/playlists/{id}/collect` | 登录 | 取消收藏 |
| GET | `/api/playlists/collected` | 登录 | 我收藏的歌单 |
| GET | `/api/playlists/mine` | 登录 | 我创建/协作的歌单 |

**歌单详情响应**

```json
{
  "code": 0, "data": {
    "id": 21, "title": "微醺节拍，给耳朵放个假", "description": "给耳朵放个假",
    "coverObjectKey": "covers/2026/12/xxx.jpg",
    "creator": { "id": 1001, "nickname": "九霖" },
    "visibility": 1, "status": "PUBLISHED", "version": 7,
    "playCount": 230, "collectCount": 45, "collected": false,
    "isOwner": false, "canEdit": false,
    "songs": [
      { "songId": 8, "title": "日光回声", "artistNames": "KAIRO", "durationSec": 68,
        "coverObjectKey": "covers/2026/12/xxx.jpg", "audioStatus": "NORMAL", "position": 1 }
    ],
    "updatedAt": "2026-12-22T12:00:00+08:00"
  }
}
```

**编辑/曲序提交请求**（必须带 `version`）

```json
// PUT /api/playlists/21
{ "title": "新标题", "description": "描述", "version": 7 }
// PUT /api/playlists/21/songs/order
{ "version": 8, "songIds": [8, 2, 9, 4] }
```

版本冲突时返回：

```json
{ "code": 40901, "message": "歌单已被其他协作者修改，请重新载入后再提交", "data": { "latestVersion": 9 } }
```

### 3.2 管理端接口（ADMIN）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/admin/playlists` | 歌单分页管理（含私密/草稿筛选） |
| PATCH | `/api/admin/playlists/{id}/status` | 上下架 / 推荐位配置 |
| PATCH | `/api/admin/playlists/{id}/featured` | 设置首页精选（可选） |
| DELETE | `/api/admin/playlists/{id}` | 管理端下架违规歌单 |

### 3.3 内部接口（`/internal/playlists/**`）

| 方法 | 路径 | 调用方 | 说明 |
|---|---|---|---|
| GET | `/internal/playlists/{id}/snapshot` | recommend、listen | 歌单信息 + 有序 `songIds` + 权限/状态 |
| POST | `/internal/playlists/snapshots` | recommend、search | 批量获取候选歌单快照（最多 100） |
| GET | `/internal/playlists/search-export` | search-service | 全量导出公开已发布歌单用于重建索引 |
| POST | `/internal/playlists/{id}/play` | behavior（可选） | 记录歌单播放计数 +1 |

**快照响应示例**

```json
{
  "code": 0,
  "data": {
    "id": 21, "title": "微醺节拍，给耳朵放个假",
    "creatorId": 1001, "visibility": 1, "status": "PUBLISHED",
    "songIds": [8, 2, 9, 4], "collectCount": 45, "playCount": 230,
    "updatedAt": "2026-12-22T12:00:00+08:00"
  }
}
```

### 3.4 错误码

| 错误码 | 含义 |
|---|---|
| 40001 | 参数错误（标题为空、曲序 songIds 非法） |
| 40101 | 未登录 |
| 40301 | 非所有者/协作者，或普通用户尝试发布公开歌单 |
| 40401 | 歌单不存在或不可见 |
| 40901 | `version` 冲突 |
| 42201 | 歌曲不存在或已下架（catalog 校验失败） |

## 4. 核心流程

### 4.1 创建 / 编辑歌单

1. 校验登录：创建者写入 `creator_id`，`visibility=0`、`status=DRAFT`、`version=0`。
2. 编辑时校验所有者或 `ACTIVE` 协作者；校验请求 `version` 与数据库一致。
3. 事务更新 `playlist`（`version = version + 1`），删除缓存。
4. 提交后发布 `playlist.changed`（仅歌单信息变更）与审计事件（管理端操作）。

### 4.2 协作提交（乐观锁）

1. 服务端读取歌单，检查操作者是否为所有者或 `playlist_collaborator.status='ACTIVE'`。
2. 校验 `version`：若不一致抛 `40901` 冲突。
3. 使用条件更新（`WHERE id=? AND version=?`）或 Redisson 锁 `lock:playlist:{id}` 保护并发提交。
4. 更新歌单与曲目同一事务提交；成功后 `version` 自动 +1。
5. 返回最新 `version`；失败回滚。

```java
@Transactional(rollbackFor = Exception.class)
public void updateWithVersion(Long playlistId, Long userId, int version, UpdateReq req) {
    Playlist p = playlistMapper.selectById(playlistId);
    if (p == null) throw new BizException(40401, "歌单不存在");
    if (!p.getCreatorId().equals(userId)
            && !collaboratorMapper.isActiveEditor(playlistId, userId)) {
        throw new BizException(40301, "无权限编辑该歌单");
    }
    int updated = playlistMapper.updateWithVersion(playlistId, version, req);
    if (updated == 0) {
        Integer latest = playlistMapper.selectVersion(playlistId);
        throw new BizException(40901, "歌单已被其他协作者修改，请重新载入", Map.of("latestVersion", latest));
    }
    // 同事务更新曲目/协作者等；事务提交后发事件
}
```

对应 SQL：

```sql
UPDATE playlist
SET title = #{title}, description = #{description}, version = version + 1, updated_at = NOW()
WHERE id = #{playlistId} AND version = #{version};
```

### 4.3 撤销协作者

- 条件：仅所有者可撤销；更新 `playlist_collaborator.status = 'REVOKED'`、`revoked_at = NOW()`。
- 撤销后，原协作者即使保留编辑页面，提交时成员资格校验失败返回 40301；其已提交的历史曲目不受影响。
- 可重新邀请：将原记录更新为 `ACTIVE` 并刷新时间（`uk(playlist_id,user_id)` 唯一）。

### 4.4 发布 / 下架

- 发布条件：所有者且（角色为 FAN 或 ADMIN，或按需求允许普通用户仅创建私密歌单）；校验歌单至少 1 首可播放歌曲。
- 发布成功后：`visibility=1`、`status=PUBLISHED`、`version+1`，删除缓存，发布 `playlist.changed`（search-service 入库索引、recommend-service 失效快照、listen 可关联）。
- 下架/删除：`status=OFFLINE`，发布 `playlist.changed`，搜索删除文档，推荐过滤掉；已收藏/历史保留引用。

### 4.5 歌单收藏

1. 校验登录与歌单可见性（私密歌单不可收藏）。
2. `INSERT IGNORE`/捕获唯一键插入 `playlist_collect`；若已存在则为幂等（或 409）。
3. `collect_count = collect_count + 1`（原子 SQL），并记录首次收藏时间（用于推荐正例）。
4. 发布 `playlist.collect.changed`（含 `userId`、`playlistId`、`collected=true`）；取消收藏为 `false`。
5. 推荐服务的评估与信号使用该事件，不直接读 playlist 库。

### 4.6 曲目排序

- 请求提交完整有序 `songIds`，服务端校验歌曲均存在于该歌单、数量一致。
- 事务内重排 `position`（先删除再批量插入或逐条更新），更新歌单 `version`，删除缓存。
- 曲目列表读取时按 `position` 升序，前端按序播放队列。

## 5. 数据模型（`music_playlist`）

| 表 | 关键字段 | 约束 |
|---|---|---|
| `playlist` | id、creator_id、title、description、cover_object_key、visibility、status、version、play_count、collect_count、created_at、updated_at | `idx_creator`、`idx_status_visibility` |
| `playlist_song` | id、playlist_id、song_id、position、added_by、created_at | `uk(playlist_id, song_id)`、`idx(playlist_id, position)` |
| `playlist_collaborator` | id、playlist_id、user_id、role、status、invited_by、created_at、revoked_at | `uk(playlist_id, user_id)`、`idx_user` |
| `playlist_collect` | id、user_id、playlist_id、created_at | `uk(user_id, playlist_id)`、`idx(playlist_id)` |

```sql
CREATE DATABASE IF NOT EXISTS music_playlist DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE music_playlist;

CREATE TABLE playlist (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  creator_id BIGINT NOT NULL,
  title VARCHAR(150) NOT NULL,
  description TEXT NULL,
  cover_object_key VARCHAR(255) NULL,
  visibility TINYINT NOT NULL DEFAULT 0 COMMENT '0私密 1公开',
  status VARCHAR(20) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/PUBLISHED/OFFLINE',
  version INT NOT NULL DEFAULT 0,
  play_count INT NOT NULL DEFAULT 0,
  collect_count INT NOT NULL DEFAULT 0,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_creator (creator_id),
  KEY idx_status_visibility (status, visibility)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='歌单';

CREATE TABLE playlist_song (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  playlist_id BIGINT NOT NULL,
  song_id BIGINT NOT NULL,
  position INT NOT NULL,
  added_by BIGINT NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_playlist_song (playlist_id, song_id),
  KEY idx_playlist_position (playlist_id, position)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='歌单曲目';

CREATE TABLE playlist_collaborator (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  playlist_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  role VARCHAR(20) NOT NULL DEFAULT 'EDITOR',
  status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/REVOKED',
  invited_by BIGINT NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  revoked_at DATETIME NULL,
  UNIQUE KEY uk_playlist_user (playlist_id, user_id),
  KEY idx_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='歌单协作者';

CREATE TABLE playlist_collect (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  playlist_id BIGINT NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_user_playlist (user_id, playlist_id),
  KEY idx_playlist (playlist_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='歌单收藏';
```

## 6. 缓存、消息与配置

### 6.1 Redis

| Key | 用途 | TTL |
|---|---|---|
| `cache:playlist:detail:{id}` | 公开歌单详情 + 曲目（含歌曲基础信息） | 30 分钟 |
| `cache:playlist:hot` | 热门公开歌单列表 | 5 分钟 |
| `lock:playlist:{id}` | Redisson 锁，协作提交与排序 | 自动续期 |

写操作（编辑、曲序、发布、下架、收藏计数变化）提交后删除详情缓存和热门缓存。私密歌单详情不做公共缓存。

### 6.2 发布事件

| routing key | 触发 | payload 关键字段 | 消费方 |
|---|---|---|---|
| `playlist.changed` | 创建/编辑/发布/下架/曲目变化 | `playlistId`、`changeType`、`visibility`、`status` | search、recommend |
| `playlist.collect.changed` | 收藏/取消收藏 | `userId`、`playlistId`、`collected`、`occurredAt` | recommend |
| `playlist.collab.invited` | 邀请协作者 | `playlistId`、`playlistTitle`、`inviterId`、`inviteeId` | notify |
| `audit.log` | 管理端操作 | 操作人、动作、对象 | audit |

```json
{
  "messageId": "uuid", "routingKey": "playlist.changed",
  "occurredAt": "2026-12-22T12:00:00+08:00", "version": 1,
  "data": { "playlistId": 21, "changeType": "PUBLISHED", "visibility": 1, "status": "PUBLISHED" }
}
```

### 6.3 配置示例

```yaml
server:
  port: 8086
spring:
  application:
    name: playlist-service
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/music_playlist?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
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
```

## 7. 权限、事务与关键约束

1. **协作版本控制**：任何修改歌单信息/曲目/曲序的请求都必须携带 `version` 并参与条件更新；冲突返回 40901 与最新版本号。
2. **成员资格**：每次提交都实时查 `playlist_collaborator` 状态，不依赖前端判断；撤销后立即失效。
3. **可见性**：私密、草稿、OFFLINE 歌单不得出现在公开列表、搜索索引与推荐候选中；详情接口按登录身份判断。
4. **发布权限**：公开歌单发布需 FAN/ADMIN（普通用户仅可创建私密歌单）；管理员可强制下架。
5. **事务边界**：歌单与曲目、协作者、收藏计数的写操作必须在单服务事务中完成；跨服务只通过 Feign 校验与 MQ 通知。
6. **歌曲校验**：添加曲目时通过 catalog-service 批量校验歌曲存在且上架；对下架歌曲给出明确提示，不静默失败。

## 8. 测试要点

| 场景 | 预期 |
|---|---|
| 普通用户创建歌单 | 默认 DRAFT/私密，version=0 |
| 普通用户直接发布公开歌单 | 40301（若按 FAN 限制） |
| 所有者添加/删除曲目、调整顺序 | 曲目与 position 正确，version 递增 |
| 两个协作者基于同一 version 提交 | 先提交成功，后提交 40901 |
| 撤销协作者后其再次提交 | 40301 |
| 非所有者邀请/撤销协作者 | 40301 |
| 收藏/重复收藏/取消收藏 | 唯一约束防重复，计数正确 |
| 私密歌单被其他用户访问详情 | 40401/40301（不泄露内容） |
| 发布歌单 | 发布 `playlist.changed`，可被搜索与推荐 |
| 曲集含不存在的歌曲 ID | 42201 |

## 9. 启动与协作

- 依赖：MySQL、Redis、RabbitMQ、catalog-service（校验歌曲，联调添加曲目时需启动）。
- 被依赖：recommend-service（歌单快照与收藏事件）、search-service（事件同步）、notify-service（协作邀请事件）、listen-service（关联歌单）。
- 本地启动：`-Xms96m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`。
