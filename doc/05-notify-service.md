# notify-service 实现方案与设计文档

> 端口：8084 ｜ 独立库：`music_notify` ｜ 技术：Spring Boot 3 + RabbitMQ + WebSocket + Redis
> 定位：站内通知中心，消费业务事件生成通知，在线经 `/ws/notify` 推送，离线落库待查

## 1. 服务定位与边界

**负责**

- 消费 RabbitMQ 通知类事件：协作邀请、评论回复、好友申请/通过、举报处理、房间邀请/被踢等
- 生成 `notification` 记录（标题、内容、类型、payload）
- 通过 WebSocket `/ws/notify` 向在线用户实时推送通知与未读数
- 提供通知列表、单条已读、全部已读、未读数接口
- 消费事件幂等，避免重复通知

**不负责**

- 不发送短信、邮件、公众号等外部渠道通知（可后续扩展）
- 不保存聊天消息（listen-service 的 `room_message` 负责）
- 不处理业务逻辑，只做“事件 → 站内通知”的转换与投递

**上下游关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 事件源 | social、playlist、listen 等服务 | 发布通知类事件到 RabbitMQ |
| 上游 | C 端前端 | `/api/notify/**`、`/ws/notify` |
| 下游 | MySQL `music_notify` | `notification` 表 |
| 中间件 | Redis（可选） | 在线会话映射、未读数缓存 |

![notify-service 架构与数据流图](./diagrams/05-notify-service.png)

## 2. 模块结构

```
notify-service
├── controller/NotifyController         通知列表、已读、未读数
├── ws
│   ├── NotifyWebSocketHandler          /ws/notify 握手、消息收发
│   └── NotifySessionRegistry            userId -> WebSocketSession 映射
├── mq/NotifyEventConsumer              消费通知事件
├── mq/NotifyMessageHandler             事件 -> 通知内容渲染
├── service/NotificationService         落库、查询、未读统计
├── mapper/NotificationMapper
├── entity/Notification
└── config/WebSocketConfig、RabbitConfig
```

| 类 | 职责 |
|---|---|
| `NotifyEventConsumer` | 消费不同 routing key 的事件，统一封装成 `NotifyCommand` |
| `NotifyMessageHandler` | 按 `type` 选择模板生成标题、内容、payload |
| `NotificationService` | 落库、幂等、列表/已读/未读统计 |
| `NotifySessionRegistry` | `ConcurrentHashMap<Long, Set<WebSocketSession>>`，支持多端登录 |
| `NotifyController` | 查询与已读接口，仅处理当前登录用户自己的通知 |

## 3. 事件订阅与通知类型

| routing key | 事件来源 | 通知类型 `type` | 生成内容示例 |
|---|---|---|---|
| `playlist.collab.invited` | playlist-service | `COLLAB_INVITE` | “{inviter} 邀请你协作编辑歌单《{title}》” |
| `social.comment.created` | social-service | `COMMENT_REPLY` | “{author} 回复了你的评论”/“评论了你的歌单” |
| `social.friend.requested` | social-service | `FRIEND_REQUEST` | “{requester} 请求添加你为好友” |
| `social.friend.accepted` | social-service | `FRIEND_ACCEPTED` | “{target} 通过了你的好友申请” |
| `social.report.handled` | social-service | `REPORT_RESULT` | “你提交的举报已处理：{result}” |
| `listen.room.invited` | listen-service | `ROOM_INVITE` | “{inviter} 邀请你加入一起听房间 {roomNo}” |
| `listen.room.kicked` | listen-service | `ROOM_KICKED` | “你已被房主移出一起听房间 {roomNo}” |
| `SYSTEM`（手动/管理端） | 管理端或内部接口 | `SYSTEM` | 系统公告、维护通知 |

> 管理员收到 `social.report.created` 时可作为 `SYSTEM` 或单独类型 `REPORT_PENDING` 推送给在线管理员，可按需启用。

## 4. WebSocket 设计（`/ws/notify`）

### 4.1 连接

- URL：`ws://localhost:8080/ws/notify?token={jwt}`，由网关转发至 notify-service。
- 握手拦截器校验 token，获取 `userId` 后注册到 `NotifySessionRegistry`；失败直接拒绝握手。
- 心跳：客户端每 30s 发 `{"type":"PING"}`，服务端回 `{"type":"PONG"}`；空闲 90s 断开清理。

### 4.2 推送消息格式

```json
{
  "type": "NOTIFY",
  "data": {
    "id": 10001,
    "notifyType": "FRIEND_REQUEST",
    "title": "新的好友申请",
    "content": "九霖 请求添加你为好友",
    "payload": { "requestId": 88, "fromUserId": 1001 },
    "readFlag": 0,
    "unreadCount": 3,
    "createdAt": "2026-12-22T12:00:00+08:00"
  }
}
```

- 同一用户多端连接：取该用户所有会话逐一发送，发送失败清理对应会话。
- 推送失败不回滚通知落库；用户重新连接后可拉取列表补齐。
- 未读数可以在每次推送时附带，也可由前端调用未读接口刷新。

## 5. 对外接口

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/notify/list` | 登录 | 分页查询当前用户通知；支持 `readFlag`、`type` 筛选 |
| GET | `/api/notify/unread-count` | 登录 | 查询未读数量 |
| POST | `/api/notify/{id}/read` | 登录 | 标记单条已读（只能操作自己的通知） |
| POST | `/api/notify/read-all` | 登录 | 全部标记已读 |
| DELETE | `/api/notify/{id}` | 登录 | 删除单条通知（逻辑删除或物理删除） |
| POST | `/internal/notify/system` | 内网 Token | 发送系统通知（可选） |

**通知列表响应**

```json
{
  "code": 0, "data": {
    "records": [
      {
        "id": 10001, "type": "ROOM_INVITE", "title": "一起听邀请",
        "content": "九霖 邀请你加入一起听房间 8F3K2A",
        "payload": { "roomId": 12, "roomNo": "8F3K2A", "inviteId": 7 },
        "readFlag": 0, "createdAt": "2026-12-22T12:00:00+08:00"
      }
    ],
    "total": 12, "page": 1, "size": 20
  }
}
```

### 5.1 错误码

| 错误码 | 含义 |
|---|---|
| 40001 | 参数错误 |
| 40101 | 未登录 |
| 40401 | 通知不存在或不属于当前用户 |

## 6. 核心流程

1. 业务服务在事务提交后发布通知类事件。
2. `NotifyEventConsumer` 手动 ack 消费事件，解析 `messageId`、`userId`、`type`、模板参数。
3. 幂等：`Redis SETNX notify:event:{messageId}`（TTL 24h）或业务唯一键；已处理直接 ack。
4. `NotifyMessageHandler` 按类型渲染标题、内容与 payload，写入 `notification`（`read_flag=0`）。
5. 查询 `NotifySessionRegistry`（或 Redis 在线集合）判断用户是否在线：
   - 在线：向 `/ws/notify` 所有会话推送通知与未读数；
   - 离线：仅落库，用户登录后通过列表接口查看。
6. 异常重试 3 次后进入死信队列；通知落库成功但推送失败不影响数据一致性。

```java
@RabbitListener(queues = "notify.queue")
public void onNotifyEvent(Message message, Channel channel,
                          @Header(AmqpHeaders.DELIVERY_TAG) long tag) throws IOException {
    NotifyEnvelope env = objectMapper.readValue(message.getBody(), NotifyEnvelope.class);
    try {
        if (!dedupService.firstTime("notify:event:" + env.getMessageId(), Duration.ofHours(24))) {
            channel.basicAck(tag, false);
            return;
        }
        Notification n = renderer.render(env);       // 模板渲染
        notificationMapper.insert(n);                // 落库
        long unread = notificationMapper.countUnread(n.getUserId());
        sessionRegistry.sendToUser(n.getUserId(), Map.of(
                "type", "NOTIFY", "data", n.withUnread(unread)));
        channel.basicAck(tag, false);
    } catch (Exception e) {
        log.error("notify 消费失败 messageId={}", env.getMessageId(), e);
        channel.basicNack(tag, false, true);
    }
}
```

## 7. 数据模型（`music_notify`）

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT PK | 主键 |
| user_id | BIGINT | 接收人 |
| type | VARCHAR(32) | 通知类型 |
| title | VARCHAR(100) | 标题 |
| content | VARCHAR(500) | 内容 |
| payload | JSON | 跳转参数（roomId、playlistId、commentId 等） |
| read_flag | TINYINT | 0 未读 1 已读 |
| created_at | DATETIME | 创建时间 |

```sql
CREATE DATABASE IF NOT EXISTS music_notify DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE music_notify;

CREATE TABLE notification (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  type VARCHAR(32) NOT NULL,
  title VARCHAR(100) NOT NULL,
  content VARCHAR(500) NOT NULL,
  payload JSON NULL,
  read_flag TINYINT NOT NULL DEFAULT 0,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_user_read_time (user_id, read_flag, created_at),
  KEY idx_user_time (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='站内通知';
```

## 8. 配置示例

```yaml
server:
  port: 8084
spring:
  application:
    name: notify-service
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/music_notify?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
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
```

## 9. 权限、安全与关键约束

- 所有 `/api/notify/**` 接口只能操作当前登录用户的通知，禁止通过 `userId` 参数越权。
- WebSocket 握手必须校验 token，未认证连接直接关闭。
- 通知内容由模板生成，不直接拼接富文本/HTML，前端按纯文本渲染。
- 通知 payload 只保存必要 ID 与路由参数，不包含隐私字段（密码、手机号、聊天正文等）。
- 消费幂等，避免重复通知；通知推送失败仅记录日志，不回滚业务事件。

## 10. 测试要点

| 场景 | 预期 |
|---|---|
| 好友申请事件 | 接收人 notifications 新增一条未读通知；在线时 WS 收到 `NOTIFY` |
| 同一事件重复投递 | 不重复生成通知 |
| 离线用户登录后拉取列表 | 可看到未读通知，未读数正确 |
| 标记单条已读、全部已读 | `read_flag` 更新，未读数减少 |
| A 尝试读取/标记 B 的通知 | 40401（不泄露存在性） |
| WebSocket 无效 token | 握手失败，连接关闭 |
| 用户多端在线 | 所有在线端都收到推送 |
| 消费异常 | 重试 3 次后进死信队列，不丢消息 |

## 11. 启动与协作

- 依赖：MySQL、RabbitMQ、Redis（可选）；事件生产方包括 social、playlist、listen。
- 本地启动：`-Xms96m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`。
- 联调顺序：先保证 HTTP 列表/已读接口，再接 WebSocket 推送与 MQ 事件。
