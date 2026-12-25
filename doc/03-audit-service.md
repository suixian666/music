# audit-service 实现方案与设计文档

> 端口：8082 ｜ 独立库：`music_audit` ｜ 技术：Spring Boot 3 + RabbitMQ + MyBatis-Plus
> 定位：操作日志审计中心，异步采集所有服务的敏感操作日志并提供管理端查询

## 1. 服务定位与边界

**负责**

- 消费 RabbitMQ `audit.log` 队列，将操作日志写入 `sys_operation_log`
- 消费幂等（`messageId` / 业务键去重）、失败重试与死信处理
- 管理端按操作人、操作类型、对象、时间范围分页查询日志
- 日志脱敏校验：禁止保存密码、token、聊天正文

**不负责**

- 不采集业务指标、不存聊天消息、不存用户行为流水
- 不主动调用业务服务，不参与业务主流程
- 不做实时告警（可后续扩展）

**上下游关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 事件源 | 所有业务服务 | 通过 AOP/手动发布 `audit.log` |
| 上游 | gateway-service | 管理端 `/api/admin/audit/**` |
| 下游 | MySQL `music_audit` | `sys_operation_log` |

![audit-service 架构与数据流图](./diagrams/03-audit-service.png)

## 2. 模块结构

```
audit-service
├── controller/AdminLogController        管理端日志查询
├── internal/InternalAuditController     备用同步写入（可选）
├── mq/AuditLogConsumer                  监听 audit.log 队列
├── mq/AuditMessageHandler               解析、校验、幂等、落库
├── service/OperationLogService          查询条件、分页、详情
├── mapper/OperationLogMapper
├── entity/OperationLog
└── config/RabbitConfig                  交换机/队列/死信绑定
```

| 类 | 职责 |
|---|---|
| `AuditLogConsumer` | `@RabbitListener(queues = "audit.log.queue")`，手动 ack |
| `AuditMessageHandler` | 校验信封字段、检查敏感字段、调用幂等逻辑 |
| `OperationLogService` | 组装查询条件，按时间倒序分页；详情脱敏输出 |
| `RabbitConfig` | 声明 `music.topic`、`audit.log.queue`、`music.dlx`、`music.dlq` |

## 3. MQ 事件

### 3.1 消费的事件信封

```json
{
  "messageId": "a3f0c1d2-xxxx",
  "routingKey": "audit.log",
  "occurredAt": "2026-12-22T12:00:00+08:00",
  "version": 1,
  "data": {
    "operatorId": 1,
    "operatorName": "admin",
    "roleCodes": "ADMIN",
    "action": "UPDATE_SONG",
    "targetType": "SONG",
    "targetId": "101",
    "result": 1,
    "ip": "127.0.0.1",
    "detail": { "title": "晴天", "before": { "status": 1 }, "after": { "status": 0 } }
  }
}
```

### 3.2 处理规则

| 字段 | 校验 |
|---|---|
| `messageId` | 非空；用于幂等去重，重复直接 ack 丢弃 |
| `operatorId` / `action` | 必填；缺失则记录为 `UNKNOWN` 并落库仍可追踪 |
| `detail` | 若包含 `password`、`token`、`content`（聊天正文）等敏感字段，剔除后再入库 |
| `occurredAt` | 解析失败使用当前时间；`created_at` 使用事件发生时间 |

## 4. 对外接口

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/admin/audit/logs` | ADMIN | 分页查询操作日志 |
| GET | `/api/admin/audit/logs/{id}` | ADMIN | 查看单条日志详情 |
| POST | `/internal/audit/record` | 内网 Token | 备用同步写入（可选，默认不开放） |

**分页查询**

`GET /api/admin/audit/logs?page=1&size=20&operatorId=1&action=UPDATE_SONG&targetType=SONG&startTime=2026-12-01T00:00:00&endTime=2026-12-31T23:59:59`

```json
{
  "code": 0, "data": {
    "records": [
      {
        "id": 9001, "operatorId": 1, "operatorName": "admin", "roleCodes": "ADMIN",
        "action": "UPDATE_SONG", "targetType": "SONG", "targetId": "101",
        "result": 1, "ip": "127.0.0.1",
        "detail": { "title": "晴天", "after": { "status": 0 } },
        "createdAt": "2026-12-22T12:00:00"
      }
    ],
    "total": 128, "page": 1, "size": 20
  }
}
```

### 4.1 错误码

| 错误码 | 含义 |
|---|---|
| 40001 | 查询时间格式错误或起止时间颠倒 |
| 40301 | 非 ADMIN 访问 |
| 40401 | 日志不存在 |

## 5. 核心流程

1. 业务服务完成写操作后，由 AOP 切面或手动调用发布 `audit.log` 事件（事务提交后发送）。
2. 消息的路由键绑定到 `audit.log.queue`，交换机和队列持久化。
3. `AuditLogConsumer` 接收消息，解析信封，校验必填字段。
4. 幂等：Redis 记录 `audit:msg:{messageId}`（TTL 24h）或数据库唯一键；已处理直接 ack。
5. 对 `detail` 做敏感字段过滤后写入 `sys_operation_log`。
6. 成功手动 ack；异常重试最多 3 次，仍失败则拒绝消息进入死信队列 `music.dlq` 并记录错误日志。
7. 管理端通过 `AdminLogController` 按条件分页查询。

```java
@RabbitListener(queues = "audit.log.queue")
public void onMessage(Message message, Channel channel,
                      @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) throws IOException {
    try {
        AuditEventEnvelope env = objectMapper.readValue(message.getBody(), AuditEventEnvelope.class);
        auditMessageHandler.handle(env); // 幂等 + 脱敏 + 落库
        channel.basicAck(deliveryTag, false);
    } catch (IdempotentSkipException e) {
        channel.basicAck(deliveryTag, false);
    } catch (Exception e) {
        log.error("audit.log 消费失败 messageId={}", ..., e);
        // 由 RabbitMQ retry 配置重试，超过次数进入死信
        channel.basicNack(deliveryTag, false, true);
    }
}
```

## 6. 数据模型（`music_audit`）

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT PK | 主键 |
| operator_id | BIGINT | 操作人 ID |
| operator_name | VARCHAR(50) | 操作人名称（冗余，便于查询） |
| role_codes | VARCHAR(100) | 操作时角色 |
| action | VARCHAR(64) | 动作编码，如 `UPDATE_SONG` |
| target_type | VARCHAR(32) | `USER` / `SONG` / `PLAYLIST` / `REPORT` 等 |
| target_id | VARCHAR(64) | 对象 ID |
| result | TINYINT | 1 成功 0 失败 |
| ip | VARCHAR(64) | 来源 IP |
| detail | JSON | 变更摘要（脱敏后） |
| created_at | DATETIME | 事件发生时间 |

```sql
CREATE DATABASE IF NOT EXISTS music_audit DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE music_audit;

CREATE TABLE sys_operation_log (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  operator_id BIGINT NULL,
  operator_name VARCHAR(50) NULL,
  role_codes VARCHAR(100) NULL,
  action VARCHAR(64) NOT NULL,
  target_type VARCHAR(32) NULL,
  target_id VARCHAR(64) NULL,
  result TINYINT NOT NULL DEFAULT 1,
  ip VARCHAR(64) NULL,
  detail JSON NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_operator_time (operator_id, created_at),
  KEY idx_target (target_type, target_id),
  KEY idx_action_time (action, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='操作日志';
```

## 7. 配置示例

```yaml
server:
  port: 8082
spring:
  application:
    name: audit-service
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/music_audit?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
    username: root
    password: ${MYSQL_PASSWORD}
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
          initial-interval: 1000ms
music:
  internal-token: ${INTERNAL_TOKEN}
```

## 8. 权限、事务与安全

- 所有查询接口在网关与 `@AdminOnly` 双重校验。
- 审计日志只增不改；不提供删除接口，避免审计证据被篡改。
- 日志详情脱敏：剔除 `password`、`passwordHash`、`token`、`authorization`、`content` 等字段。
- 写入不在业务事务中：业务服务发布事件失败只记日志，不回滚业务主流程（保证可用性优先）。
- 消费失败的消息进入死信队列，由管理端或日志排查后人工处理。

## 9. 测试要点

| 场景 | 预期 |
|---|---|
| 业务服务发布 `audit.log` | 消费后日志表新增一条记录，ack 成功 |
| 同一 `messageId` 重复发送 | 只落库一次，重复消息直接 ack |
| `detail` 中含 `password` | 入库后敏感字段被剔除 |
| 消费处理抛异常 | 重试 3 次后进入死信队列，不丢消息 |
| ADMIN 分页查询日志 | 返回分页数据，支持按操作人/动作/对象/时间筛选 |
| USER 访问 `/api/admin/audit/logs` | 403 |
| 时间参数格式错误 | 40001 |

## 10. 启动与协作

- 依赖：MySQL、RabbitMQ。
- 所有业务服务通过 `music-common` 中的 `AuditPublisher` 统一发布事件，避免各自实现格式不一致。
- 本地启动：`-Xms96m -Xmx192m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`。
