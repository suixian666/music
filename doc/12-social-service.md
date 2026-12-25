# social-service 实现方案与设计文档

> 端口：8091 ｜ 独立库：`music_social` ｜ 技术：Spring Boot 3 + MyBatis-Plus + Redis + RabbitMQ
> 定位：社区互动与好友中心，负责评论/回复/点赞、话题、举报、双向好友申请与关系

## 1. 服务定位与边界

**负责**

- 歌单/歌曲/话题的评论发布、回复、评论列表、点赞与取消点赞
- 音乐话题的创建、列表、详情、状态管理
- 举报提交与管理端审核处理（隐藏评论/话题等）
- 双向好友申请（申请、同意、拒绝、取消）与好友关系维护（`friendship`）
- 为 listen-service 提供好友关系校验内部接口
- 发布通知类事件与审计事件

**不负责**

- 不维护歌单、歌曲、用户主数据（分别通过 playlist/catalog/auth 查询）
- 不发送通知（notify-service 消费事件后推送）
- 不处理一起听房间逻辑（listen-service）
- 不管理用户账号与登录（auth-service）

**上下游关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 上游 | gateway-service、C 端、管理端 | `/api/social/**`、`/api/admin/social/**` |
| 下游（存储） | MySQL `music_social`、Redis | 6 张表；点赞缓存/计数 |
| 下游（内部） | auth-service、playlist/catalog（校验目标可选） | 用户昵称头像、对象存在性 |
| 事件 | RabbitMQ | 评论、好友、举报相关事件 → notify-service |

![social-service 架构与数据流图](./diagrams/12-social-service.png)

## 2. 模块结构

```
social-service
├── controller
│   ├── CommentController          评论列表/发表/回复/点赞
│   ├── TopicController            话题列表/详情/发起
│   ├── FriendController           好友申请/通过/拒绝/列表
│   ├── ReportController           举报提交/我的举报
│   └── AdminSocialController      管理端隐藏/举报处理
├── internal/InternalSocialController   /internal/social/friends/check 等
├── service
│   ├── CommentService / CommentLikeService
│   ├── TopicService
│   ├── FriendService
│   ├── ReportService
│   └── SocialEventPublisher       发布通知事件与审计事件
├── mapper                          6 张表 Mapper
├── feign/AuthClient / PlaylistClient / CatalogClient
├── config
└── entity / dto
```

| 类 | 职责 |
|---|---|
| `CommentService` | 校验目标与内容、构建评论树、回复、逻辑隐藏 |
| `FriendService` | 申请流转（PENDING→ACCEPTED/REJECTED/CANCELLED），事务写 `friendship` |
| `ReportService` | 举报落库、管理端审核、通知举报人 |
| `SocialEventPublisher` | 事件映射：评论、好友、举报 → MQ routing key |

## 3. 接口设计

### 3.1 评论与点赞

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/social/comments` | 公开 | 按 `targetType`（PLAYLIST/SONG/TOPIC）、`targetId` 分页查评论（含回复） |
| POST | `/api/social/comments` | 登录 | 发表评论：`{ targetType, targetId, content, parentId? }` |
| DELETE | `/api/social/comments/{id}` | 作者/ADMIN | 逻辑删除/隐藏 |
| POST | `/api/social/comments/{id}/like` | 登录 | 点赞评论（幂等） |
| DELETE | `/api/social/comments/{id}/like` | 登录 | 取消点赞 |

**评论请求/响应**

```json
// POST /api/social/comments
{ "targetType": "PLAYLIST", "targetId": 21, "content": "这张歌单很适合睡前听", "parentId": null }
```

```json
// GET /api/social/comments?targetType=PLAYLIST&targetId=21&page=1&size=20
{
  "code": 0, "data": {
    "total": 12, "page": 1, "size": 20,
    "records": [
      {
        "id": 501, "userId": 1002, "author": { "nickname": "阿泽", "avatarUrl": "/media/music-avatar/x.jpg" },
        "targetType": "PLAYLIST", "targetId": 21, "rootId": null, "parentId": null,
        "content": "这张歌单很适合睡前听", "likeCount": 3, "liked": true,
        "status": "NORMAL", "createdAt": "2026-12-22T12:00:00+08:00",
        "replies": [
          { "id": 502, "userId": 1001, "rootId": 501, "parentId": 501, "content": "同感",
            "likeCount": 0, "createdAt": "2026-12-22T12:05:00+08:00" }
        ]
      }
    ]
  }
}
```

规则：内容 1–500 字，做敏感词/XSS 过滤（返回纯文本，前端不可直接渲染 HTML）；`parentId` 存在时校验同一目标、设置 `root_id`，回复深度最多 2 层（按需）；`targetType` 对应目标需存在且可见（歌单调用 playlist 内部接口或由事件最终清理，简化版可仅校验枚举与 ID 合法，前端从歌单页进入）。

**点赞**：`comment_like` 唯一键 `(comment_id, user_id)` 防重复；点赞状态变化原子更新 `comment.like_count`，并发用 SQL `like_count = like_count + 1` 或 Redis 计数回写（以 DB 为准，Redis 可做缓存）。

### 3.2 话题

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/social/topics` | 公开 | 分页查询话题（最新/热门） |
| GET | `/api/social/topics/{id}` | 公开 | 话题详情 |
| POST | `/api/social/topics` | FAN / ADMIN | 发起话题：`{ title, content }` |
| PATCH | `/api/social/topics/{id}` | 作者/ADMIN | 编辑话题 |
| DELETE | `/api/social/topics/{id}` | 作者/ADMIN | 逻辑删除/隐藏 |

### 3.3 好友关系

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| POST | `/api/social/friends/requests` | 登录 | 发送好友申请：`{ targetUserId, message? }` |
| GET | `/api/social/friends/requests/received` | 登录 | 收到的待处理申请 |
| GET | `/api/social/friends/requests/sent` | 登录 | 我发出的申请 |
| POST | `/api/social/friends/requests/{id}/accept` | 登录（接收人） | 同意申请 |
| POST | `/api/social/friends/requests/{id}/reject` | 登录（接收人） | 拒绝申请 |
| POST | `/api/social/friends/requests/{id}/cancel` | 登录（发起人） | 撤回申请 |
| GET | `/api/social/friends` | 登录 | 我的好友列表（含昵称、头像、在线状态可选） |
| DELETE | `/api/social/friends/{userId}` | 登录 | 解除好友关系 |

**申请规则**

- 不能加自己为好友；若已存在 `friendship` 返回幂等成功/提示已是好友。
- 同一对用户 `uk(requester_id, target_id)` 唯一；被拒绝后可重新申请（更新原记录为 PENDING 并刷新时间）。
- 若对方也向我发出 PENDING 申请，可自动接受（或提示直接同意），按需实现；至少保证重复申请不产生多条记录。
- 同意时同一事务：更新 `friend_request.status=ACCEPTED` + `handled_at`；插入 `friendship(user_low_id, user_high_id, request_id)`；提交后发布事件通知发起人。

### 3.4 举报

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| POST | `/api/social/reports` | 登录 | 提交举报：`{ targetType, targetId, reason }` |
| GET | `/api/social/reports/mine` | 登录 | 我提交的举报及处理状态 |
| GET | `/api/admin/social/reports` | ADMIN | 管理端举报列表（按状态筛选） |
| POST | `/api/admin/social/reports/{id}/handle` | ADMIN | 处理举报：`{ decision: ACCEPT/REJECT, handleNote, action? }` |
| PATCH | `/api/admin/social/comments/{id}/status` | ADMIN | 隐藏/恢复评论 |
| PATCH | `/api/admin/social/topics/{id}/status` | ADMIN | 隐藏/恢复话题 |

处理 `ACCEPT` 时：更新举报为 `ACCEPTED`，可按需隐藏对应评论/话题（`status=HIDDEN`）；提交后发布 `social.report.handled` 通知举报人。`REJECT` 更新为 `REJECTED` 并通知。

### 3.5 内部接口（`/internal/social/**`）

| 方法 | 路径 | 调用方 | 说明 |
|---|---|---|---|
| GET | `/internal/social/friends/check?userIdA=&userIdB=` | listen-service | 判断两人是否为好友，返回 `{ "friends": true }` |
| GET | `/internal/social/friends/{userId}/ids` | listen-service | 返回好友 ID 列表（邀请好友下拉） |
| POST | `/internal/social/comments/count` | playlist/catalog | 批量统计目标评论数（可选） |

### 3.6 错误码

| 错误码 | 含义 |
|---|---|
| 40001 | 参数错误（内容为空/超长、目标类型非法） |
| 40002 | 评论/话题/申请状态不允许该操作 |
| 40301 | 非作者/非接收人/非 ADMIN |
| 40401 | 评论、话题、申请不存在 |
| 42901 | 评论/好友申请过于频繁 |

## 4. 核心流程

### 4.1 发表评论与回复

1. 校验登录，参数校验（目标类型、内容长度、去除首尾空白）。
2. 校验目标对象存在（可选，通过内部 Feign 查询，超时可降级为放行并异步清理）；`parentId` 存在时查询父评论：同一 `target_type/target_id`，设置 `root_id = parent.root_id ?? parent.id`，`parent_id = parentId`。
3. 写入 `comment`（`status=NORMAL`、`like_count=0`），返回评论详情。
4. 若为目标作者/被回复者/被提及者且不是自己，发布 `social.comment.created` 事件供 notify-service 通知。
5. 管理端隐藏评论时更新 `status=HIDDEN`，公开列表过滤 `status=NORMAL`。

### 4.2 点赞

1. 校验评论存在且 `status=NORMAL`（隐藏评论不可点赞）。
2. 开启事务：插入 `comment_like`（捕获唯一键冲突 → 返回已点赞，幂等）；成功则 `UPDATE comment SET like_count = like_count + 1 WHERE id = ?`。
3. 取消点赞：删除 `comment_like`；若影响行数 > 0 则 `like_count = GREATEST(like_count - 1, 0)`。
4. 返回最新 `likeCount` 与 `liked` 状态；列表查询时批量查当前用户的点赞集合（避免 N+1）。

### 4.3 好友申请与通过

```
A 发起申请 → 校验 A≠B、非好友、无待处理重复
  → INSERT/UPDATE friend_request(PENDING)
  → 发布 social.friend.requested（通知 B）
B 同意 → 事务：更新 request=ACCEPTED，插入 friendship(low, high, request_id)
  → 发布 social.friend.accepted（通知 A）
B 拒绝 → 更新 request=REJECTED，handled_at=NOW；A 可重新申请
```

`friendship` 归一化存储：`user_low_id = min(A,B)`，`user_high_id = max(A,B)`，`uk(user_low_id, user_high_id)` 防重复；查询好友时 `WHERE user_low_id=? OR user_high_id=?`，分别索引两条。

### 4.4 举报处理

1. 用户提交举报：校验目标类型与原因长度（1–500），写入 `report(PENDING)`；发布 `social.report.created`（可通知管理员）。
2. 同一用户对同一对象重复 PENDING 举报：返回已有举报或拒绝重复（按实现约定）。
3. ADMIN 处理：校验举报为 PENDING，`decision=ACCEPT/REJECT`；事务更新 `report` 状态、`handled_by`、`handle_note`、`handled_at`；必要时更新目标评论/话题 `status=HIDDEN`。
4. 发布 `social.report.handled`（`reporterId`、`reportId`、`decision`）→ notify-service 通知举报人。

## 5. 数据模型（`music_social`）

| 表 | 关键字段 | 约束/索引 |
|---|---|---|
| `comment` | id、user_id、target_type、target_id、root_id、parent_id、content、like_count、status、created_at | `idx_target_time(target_type,target_id,created_at)`、`idx_user` |
| `comment_like` | id、comment_id、user_id、created_at | `uk(comment_id,user_id)` |
| `topic` | id、creator_id、title、content、status、created_at、updated_at | `idx_status_time(status,created_at)`、`idx_creator` |
| `report` | id、reporter_id、target_type、target_id、reason、status、handled_by、handle_note、created_at、handled_at | `idx_status_time(status,created_at)`、`idx_target` |
| `friend_request` | id、requester_id、target_id、message、status、created_at、handled_at | `uk(requester_id,target_id)`、`idx_target_status(target_id,status)` |
| `friendship` | id、user_low_id、user_high_id、request_id、created_at | `uk(user_low_id,user_high_id)`、`idx_high(user_high_id)` |

```sql
CREATE DATABASE IF NOT EXISTS music_social DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE music_social;

CREATE TABLE comment (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  target_type VARCHAR(20) NOT NULL COMMENT 'PLAYLIST/SONG/TOPIC',
  target_id BIGINT NOT NULL,
  root_id BIGINT NULL,
  parent_id BIGINT NULL,
  content VARCHAR(1000) NOT NULL,
  like_count INT NOT NULL DEFAULT 0,
  status VARCHAR(20) NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL/HIDDEN/PENDING',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_target_time (target_type, target_id, created_at),
  KEY idx_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='评论';

CREATE TABLE comment_like (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  comment_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_comment_user (comment_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='评论点赞';

CREATE TABLE topic (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  creator_id BIGINT NOT NULL,
  title VARCHAR(150) NOT NULL,
  content TEXT NULL,
  status VARCHAR(20) NOT NULL DEFAULT 'NORMAL',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_status_time (status, created_at),
  KEY idx_creator (creator_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='话题';

CREATE TABLE report (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  reporter_id BIGINT NOT NULL,
  target_type VARCHAR(20) NOT NULL COMMENT 'COMMENT/TOPIC/PLAYLIST/USER',
  target_id BIGINT NOT NULL,
  reason VARCHAR(500) NOT NULL,
  status VARCHAR(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/ACCEPTED/REJECTED',
  handled_by BIGINT NULL,
  handle_note VARCHAR(500) NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  handled_at DATETIME NULL,
  KEY idx_status_time (status, created_at),
  KEY idx_target (target_type, target_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='举报';

CREATE TABLE friend_request (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  requester_id BIGINT NOT NULL,
  target_id BIGINT NOT NULL,
  message VARCHAR(255) NULL,
  status VARCHAR(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/ACCEPTED/REJECTED/CANCELLED',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  handled_at DATETIME NULL,
  UNIQUE KEY uk_requester_target (requester_id, target_id),
  KEY idx_target_status (target_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='好友申请';

CREATE TABLE friendship (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_low_id BIGINT NOT NULL,
  user_high_id BIGINT NOT NULL,
  request_id BIGINT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_friend_pair (user_low_id, user_high_id),
  KEY idx_high (user_high_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='好友关系';
```

## 6. 事件与缓存

### 6.1 发布事件

| routing key | 触发 | data 关键字段 | 消费方 |
|---|---|---|---|
| `social.comment.created` | 新评论/回复 | commentId、targetType、targetId、authorId、targetOwnerId、parentId、content 摘要 | notify |
| `social.friend.requested` | 好友申请 | requestId、requesterId、targetId、message | notify |
| `social.friend.accepted` | 同意/建立好友 | requestId、requesterId、targetId | notify |
| `social.report.created` | 新举报 | reportId、reporterId、targetType、targetId | notify（管理员可选） |
| `social.report.handled` | 举报处理完成 | reportId、reporterId、decision | notify |
| `audit.log` | 管理端隐藏/处理动作 | 操作人、动作、对象 | audit |

### 6.2 Redis

| Key | 用途 | TTL |
|---|---|---|
| `cache:social:comment:like:{commentId}` | 评论点赞数缓存（可选，以 DB 为准） | 5 分钟 |
| `social:limit:comment:{userId}` | 评论频率限制（也可由网关限流） | 1 分钟 |
| `cache:social:hot-topics` | 热门话题列表缓存（可选） | 5 分钟 |

## 7. 配置示例

```yaml
server:
  port: 8091
spring:
  application:
    name: social-service
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/music_social?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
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

## 8. 权限、事务与关键约束

1. 评论/话题/举报/好友接口需要登录；匿名仅可浏览公开评论列表与话题。
2. 用户只能删除自己的评论/话题、处理自己的好友申请、查看自己的通知类举报；越权返回 403/404。
3. 好友关系用 `user_low_id/user_high_id` 归一化唯一键；同意好友必须在同一事务完成申请状态更新与关系插入。
4. 点赞唯一键防重，计数使用原子 SQL 更新，不使用读后内存累加。
5. 隐藏评论/话题由 ADMIN 操作，写操作记录审计日志；被隐藏内容不返回给普通用户。
6. 用户输入只保存纯文本，前端按文本渲染；敏感词过滤与举报机制兜底。

## 9. 测试要点

| 场景 | 预期 |
|---|---|
| 发表评论/回复 | 落库正确，回复挂到根评论；发布通知事件 |
| 空/超长评论 | 40001 |
| 点赞/重复点赞/取消点赞 | 唯一键防重，like_count 正确 |
| 用户 A 删除 B 的评论 | 403 |
| 好友申请正常流转 | PENDING→ACCEPTED，friendship 插入；重复申请不重复创建 |
| 加自己为好友 | 40001 或 40002 |
| 已是好友再次申请 | 幂等/提示已是好友 |
| 解除好友 | friendship 删除，双方列表不再出现 |
| 两人好友校验内部接口 | 互为好友返回 true，否则 false |
| 举报提交→处理 | 状态更新、违规内容隐藏、举报人收到结果事件 |
| 非 ADMIN 访问举报处理 | 403 |
| 重复 PENDING 申请/举报 | 不产生脏数据或明确提示 |

## 10. 启动与协作

- 依赖：MySQL、Redis、RabbitMQ；通知事件下游为 notify-service。
- 被依赖：listen-service（好友关系校验、邀请好友列表）；前端社区页面、歌单详情评论。
- 本地启动：`-Xms96m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`。
