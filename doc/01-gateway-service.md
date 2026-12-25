# gateway-service 实现方案与设计文档

> 端口：8080 ｜ 数据库：无 ｜ 技术：Spring Cloud Gateway（WebFlux）+ JWT 验签 + Redis ｜ JDK 21
> 定位：系统唯一对外入口，负责路由转发、登录鉴权、角色拦截、限流、跨域与 WebSocket 转发

## 1. 服务定位与边界

**负责**

- 接收 music-web（C 端）与 music-admin（管理端）的全部 HTTP / WebSocket 请求
- 按路径路由到 12 个 Java 业务服务与 1 个 Python 引擎以外的服务
- 验签 JWT，识别用户 ID 与角色
- 对 `/api/admin/**` 做 ADMIN 角色拦截
- 对登录、注册、评论、播放上报、推荐刷新等接口限流
- 处理 CORS，转发 `/ws/listen`、`/ws/notify` 长连接
- 统一返回 401 / 403 / 429 / 503 等网关级错误

**不负责**

- 不连接 MySQL、ES、MinIO、RabbitMQ
- 不做任何业务逻辑与数据计算
- 不暴露 `/internal/**` 内部接口

**依赖关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 上游 | music-web、music-admin | HTTP / WebSocket 客户端 |
| 下游 | 各业务微服务 | 通过 Nacos 服务发现 + LoadBalancer 转发 |
| 中间件 | Nacos、Redis | 路由配置/服务发现；令牌版本、限流计数 |

![gateway-service 架构与数据流图](./diagrams/01-gateway-service.png)

## 2. 模块结构

| 模块 / 类 | 职责 |
|---|---|
| `GatewayApplication` | 启动类，开启 Nacos 服务发现 |
| `config/RouteConfig`（或 yml 路由） | 定义 `/api/**`、`/ws/**` 路由规则 |
| `filter/AuthGlobalFilter`（JWT） | 白名单放行、JWT 验签、身份头注入 |
| `filter/HeaderSanitizeFilter` | 清除客户端伪造的 `X-User-Id`、`X-Role`、`X-Internal-Token` |
| `filter/AdminRoleFilter` | `/api/admin/**` 校验 ADMIN 角色 |
| `filter/RateLimitFilter` | 基于 Redis 的滑动窗口/令牌桶限流 |
| `config/CorsConfig` | CORS 规则，允许两个前端来源 |
| `handler/GatewayExceptionHandler` | 统一 JSON 错误响应 |
| `config/WebSocketRouteConfig` | `lb:ws://listen-service`、`lb:ws://notify-service` 路由 |

## 3. 路由设计

| 路径匹配 | 目标服务 | 鉴权 | 说明 |
|---|---|---|---|
| `/api/auth/**` | auth-service | 白名单部分放行 | 登录/注册放行，其余需登录 |
| `/api/catalog/**` | catalog-service | 公开 GET 只读放行，写接口需 FAN/ADMIN | 曲库查询 |
| `/api/playlists/**` | playlist-service | 公开歌单 GET 可放行，其余需登录 | 歌单与协作 |
| `/api/behavior/**` | behavior-service | 需登录 | 播放事件、收藏、历史、排除 |
| `/api/recommend/**` | recommend-service | 需登录 | 首页、每日、雷达、画像 |
| `/api/stats/**` | stats-service | 需登录 | 统计、偏好分析、年度总结 |
| `/api/social/**` | social-service | 评论/话题 GET 可公开，写操作需登录 | 评论、话题、举报、好友 |
| `/api/rooms/**` | listen-service | 需登录 | 房间 HTTP 接口 |
| `/api/search/**` | search-service | 公开只读 | 全文检索 |
| `/api/notify/**` | notify-service | 需登录 | 通知列表与已读 |
| `/api/files/**` | file-service | 上传需登录，公开图片经 `/media/**` 由 Nginx 提供 | 文件接口 |
| `/api/admin/**` | 对应业务服务（路径透传） | 必须 ADMIN | 管理端统一前缀 |
| `/ws/listen/**` | `lb:ws://listen-service` | 握手时携带 token 校验 | 一起听房间长连接 |
| `/ws/notify/**` | `lb:ws://notify-service` | 握手时携带 token 校验 | 通知推送长连接 |
| `/internal/**` | **不配置路由** | — | 仅服务间内网 Feign 调用 |

### 3.1 白名单

```
/api/auth/register
/api/auth/login
/api/catalog/**          (仅 GET)
/api/playlists/public/** (仅 GET)
/api/search/**           (仅 GET)
/actuator/health
```

> 白名单按「路径 + 方法」判断，不能仅按路径前缀放行；写方法与个人资源一律需要登录。

### 3.2 请求头透传约定

| Header | 网关处理 |
|---|---|
| `authorization` | 原样透传 `Bearer <JWT>`，供业务服务二次验签 |
| `X-User-Id` | 网关校验后写入；外部传入一律删除 |
| `X-Role` | 网关校验后写入角色码，如 `USER,FAN` |
| `X-Internal-Token` | 外部传入一律删除；内部调用绕过网关自行携带 |
| `X-Trace-Id` | 无则生成 UUID，透传全链路 |

## 4. 核心流程

### 4.1 HTTP 鉴权与转发

1. `HeaderSanitizeFilter` 最先执行：删除客户端伪造的 `X-User-Id`、`X-Role`、`X-Internal-Token`。
2. 判断是否白名单（路径 + 方法）：命中则直接进入路由转发。
3. `AuthGlobalFilter` 读取 `Authorization` 请求头，用 `music.jwt.secret` 验签并校验有效期；失败返回 401。
4. 从会话中取 `userId`、`roles`，写入内部请求头。
5. 若路径以 `/api/admin/` 开头，校验角色包含 `ADMIN`，否则返回 403。
6. 命中限流规则则执行 Redis 计数，超限返回 429。
7. 经 `ReactiveLoadBalancerClientFilter` 转发到目标服务；下游超时或不可用返回 503。

伪代码：

```java
@Component
public class AuthGlobalFilter implements GlobalFilter, Ordered {
    private static final Set<String> WHITE = Set.of(
        "/api/auth/login", "/api/auth/register", "/actuator/health");

    private final JwtVerifier jwt; // 封装 JWT 验签与 claims 解析
    private final RedisRateLimiter limiter;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest req = exchange.getRequest();
        String path = req.getURI().getPath();
        String method = req.getMethod().name();

        // 1. 清除客户端伪造头
        ServerHttpRequest clean = req.mutate().headers(h -> {
            h.remove("X-User-Id");
            h.remove("X-Role");
            h.remove("X-Internal-Token");
        }).build();

        // 2. 白名单：路径 + 方法
        if (isWhite(path, method)) {
            return chain.filter(exchange.mutate().request(clean).build());
        }

        // 3. JWT 验签
        LoginUser user = sa.currentUser(clean);
        if (user == null) return writeError(exchange, 401, "未登录或登录已过期");

        // 4. 管理端角色校验
        if (path.startsWith("/api/admin/") && !user.hasRole("ADMIN")) {
            return writeError(exchange, 403, "无管理员权限");
        }

        // 5. 限流
        if (!limiter.tryAcquire(path, user.userId())) {
            return writeError(exchange, 429, "请求过于频繁，请稍后再试");
        }

        // 6. 注入身份并转发
        ServerHttpRequest authed = clean.mutate().headers(h -> {
            h.set("X-User-Id", String.valueOf(user.userId()));
            h.set("X-Role", String.join(",", user.roles()));
        }).build();
        return chain.filter(exchange.mutate().request(authed).build());
    }

    @Override
    public int getOrder() { return -100; }
}
```

### 4.2 WebSocket 转发

- 路由使用 `lb:ws://listen-service` 与 `lb:ws://notify-service`。
- 握手阶段由业务服务（或网关过滤器）校验 token，查询参数示例：`/ws/listen?roomId=1&token=xxx`。
- 转发后网关只维护连接通道，消息广播、心跳、会话注册均由 listen-service / notify-service 负责。
- 连接断开时由业务服务感知，网关不保存业务状态，便于服务重启后客户端自动重连。

### 4.3 限流规则

| 场景 | Key 维度 | 建议阈值（可放 Nacos 配置） |
|---|---|---|
| 登录 / 注册 | IP + 账号 | 10 次 / 分钟 |
| 播放事件上报 | userId | 120 次 / 分钟 |
| 评论 / 话题 | userId | 20 次 / 分钟 |
| 推荐刷新 | userId | 10 次 / 分钟 |
| 搜索 | IP | 60 次 / 分钟 |

限流实现可用 Redis + Lua 固定窗口/滑动窗口（或 Spring Cloud Gateway RequestRateLimiter）；超限统一返回 429。

### 4.4 统一错误响应

```json
{ "code": 40101, "message": "未登录或登录已过期", "data": null, "traceId": "..." }
```

## 5. 配置示例

```yaml
server:
  port: 8080
spring:
  application:
    name: gateway-service
  cloud:
    nacos:
      discovery:
        server-addr: 127.0.0.1:8848
      config:
        server-addr: 127.0.0.1:8848
        import-check:
          enabled: false
    gateway:
      routes:
        - id: auth-service
          uri: lb://auth-service
          predicates:
            - Path=/api/auth/**,/api/admin/users/**
        - id: catalog-service
          uri: lb://catalog-service
          predicates:
            - Path=/api/catalog/**,/api/admin/catalog/**
        - id: playlist-service
          uri: lb://playlist-service
          predicates:
            - Path=/api/playlists/**,/api/admin/playlists/**
        - id: behavior-service
          uri: lb://behavior-service
          predicates:
            - Path=/api/behavior/**
        - id: recommend-service
          uri: lb://recommend-service
          predicates:
            - Path=/api/recommend/**
        - id: stats-service
          uri: lb://stats-service
          predicates:
            - Path=/api/stats/**
        - id: social-service
          uri: lb://social-service
          predicates:
            - Path=/api/social/**,/api/admin/social/**
        - id: listen-service
          uri: lb://listen-service
          predicates:
            - Path=/api/rooms/**
        - id: listen-ws
          uri: lb:ws://listen-service
          predicates:
            - Path=/ws/listen/**
        - id: notify-service
          uri: lb://notify-service
          predicates:
            - Path=/api/notify/**
        - id: notify-ws
          uri: lb:ws://notify-service
          predicates:
            - Path=/ws/notify/**
        - id: search-service
          uri: lb://search-service
          predicates:
            - Path=/api/search/**,/api/admin/search/**
        - id: file-service
          uri: lb://file-service
          predicates:
            - Path=/api/files/**,/api/admin/files/**
        - id: audit-service
          uri: lb://audit-service
          predicates:
            - Path=/api/admin/audit/**
      globalcors:
        cors-configurations:
          '[/**]':
            allowed-origins:
              - http://localhost:5173
              - http://localhost:5174
            allowed-methods: "*"
            allowed-headers: "*"
            allow-credentials: true

music:
  jwt:
    secret: ${JWT_SECRET}
    issuer: ${JWT_ISSUER:music-auth}
    # JWT 无状态；强制下线通过 Redis 令牌版本号比对（后续增强）
    token-version-key: music:auth:token-version
```

## 6. 安全与关键约束

1. **身份头清洗必须先于业务转发**：否则攻击者可伪造 `X-User-Id` 越权访问。
2. `/internal/**` 一律不配置路由；内部接口由业务服务拦截器校验 `X-Internal-Token`。
3. 白名单只放行公开只读接口，任何写操作必须登录；管理端统一走 `/api/admin/**`。
4. 网关只做粗粒度角色判断（ADMIN），具体资源归属、乐迷权限仍由各业务服务二次校验。
5. CORS 仅允许配置的前端来源，不使用 `*` 搭配凭证。

## 7. 测试要点

- 未登录访问受保护接口 → 401；伪造 `X-User-Id` 访问 → 被清洗后 401。
- USER 访问 `/api/admin/catalog/songs` → 403；ADMIN 正常转发。
- 白名单接口（登录、公开歌曲查询）无需 token 可访问。
- 高频调用登录/播放上报触发 429。
- `/ws/listen` 握手与转发正常；服务实例下线后重连恢复。
- 超时或下游宕机时返回 503，不返回网关堆栈。
- `/internal/auth/users/1` 经网关访问 → 404。

## 8. 启动依赖与协作

- 启动前：Nacos、Redis 已启动；下游服务可部分不在线（仅影响对应路由）。
- 推荐启动顺序：Nacos/Redis → auth-service → 其他业务服务 → gateway-service。
- 本地运行参数：`-Xms96m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`。
