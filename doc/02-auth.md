# auth 实现方案与设计文档

> 端口：8081 ｜ 独立库：`music_auth` ｜ 技术：Spring Boot 3.3.6 + MyBatis-Plus + JWT（HS256）+ Redis + BCrypt
> 定位：认证、会话与 RBAC 权限中心，负责登录注册、用户角色、权限点、角色权限配置、登录日志与强制下线

## 1. 服务定位与边界

**负责**

- 用户注册、登录、退出、当前用户信息
- 密码校验（BCrypt）、账号状态（启用/禁用）
- 用户、角色（USER / FAN / ADMIN）、用户角色关联
- **权限点字典（`sys_permission`）与角色权限授权（`sys_role_permission`）管理**
- **按用户实时计算有效角色与有效权限，角色写入 JWT 供下游服务校验**
- JWT 签发与验签；禁用用户时递增 Redis 令牌版本号，使旧令牌立即失效
- 权限/角色变更后的缓存失效与同步
- 登录日志（成功/失败、IP、UA）记录与查询
- 用户、角色、权限与授权等敏感管理操作发布 `audit.log` 到 audit-service

**不负责**

- 不维护歌单、曲库、行为、推荐等业务数据
- 不替业务服务做资源归属校验（例如“歌单是否属于当前用户”由 playlist-service 负责）
- 不做具体业务规则，只提供角色/权限判定依据
- 好友、评论、通知等社交业务不在本服务

**上下游关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 上游 | gateway | `/api/auth/**`、`/api/admin/**` |
| 上游（内部） | 其他业务服务 | Feign 查询用户资料、角色、有效权限 |
| 下游 | MySQL `music_auth` | 6 张表：用户、角色、用户角色、登录日志、权限点、角色权限 |
| 中间件 | Redis、RabbitMQ | 令牌版本、角色/权限缓存；发布 `audit.log` |

![auth 架构与数据流图](./diagrams/02-auth.png)

## 2. 权限模型设计

### 2.1 RBAC 模型

本服务采用「用户—角色—权限点」三层 RBAC 模型：

```text
sys_user ──N:M── sys_role ──N:M── sys_permission
  (用户)  sys_user_role  (角色)  sys_role_permission  (权限点)
```

- **用户**：只保存账号信息，不直接绑定权限点。
- **角色**：`USER`（普通用户）、`FAN`（乐迷）、`ADMIN`（系统管理员）；角色编码固定，不通过接口随意增删。
- **权限点**：最小授权粒度，使用「模块:资源:操作」编码，例如 `catalog:song:manage`、`auth:permission:manage`。
- **授权关系**：角色通过 `sys_role_permission` 绑定权限点；一个权限点可授予多个角色，一个角色可有多个权限点。
- **通配权限**：`*` 表示全部权限，默认仅授予 `ADMIN` 角色；权限点当前作为字典维护，接口级校验以角色级 `@AdminOnly` 为主，后续可将 perms 写入 JWT 再做细粒度判断。

权限点编码约定：

```text
<domain>:<resource>:<action>
┌────────┬──────────┬────────┐
│ 模块   │ 资源     │ 操作   │
├────────┼──────────┼────────┤
│ auth   │ permission│ manage │
│ catalog│ song     │ manage │
│ social │ report   │ handle │
└────────┴──────────┴────────┘
```

### 2.2 有效权限计算规则

登录用户的有效权限 = 该用户所有角色下、**关联有效且权限点有效**的权限编码并集：

```sql
SELECT DISTINCT p.code
FROM sys_user_role ur
JOIN sys_role r ON r.id = ur.role_id
JOIN sys_role_permission rp ON rp.role_id = r.id AND rp.active = 1
JOIN sys_permission p ON p.id = rp.permission_id AND p.active = 1
WHERE ur.user_id = #{userId};
```

补充规则：

- 当用户拥有 `ADMIN` 角色或已绑定 `*` 权限时，返回结果包含 `*`，前端按“全部权限”处理。
- 若某权限点被停用（`sys_permission.active = 0`），即使 `sys_role_permission.active = 1`，也不会出现在有效权限中；重新启用后自动恢复。
- 若某条角色授权被回收（`sys_role_permission.active = 0`），该权限不再生效，但保留历史记录便于审计与重新启用。
- 用户没有任何角色或角色未绑定权限时，有效权限为空列表，不代表未登录。
- 权限点 `code` 创建后不可修改，因为审计与后续权限下发依赖该编码；如需变更，应新建权限点并迁移授权关系。

### 2.3 关键设计决策

| 决策 | 说明 |
|---|---|
| 权限表使用 `code + name + module` | `code` 作为程序判定标识且唯一；`name` 仅做后台展示；`module` 用于权限分组与筛选 |
| 角色权限表使用自增 `id` + 唯一键 | 与 `sys_user_role` 保持一致，便于 MyBatis-Plus 单主键实体操作；`uk_role_permission(role_id, permission_id)` 防重复授权 |
| `active` 软回收 | 权限点停用、角色回收授权均不物理删除，保留历史；所有有效权限查询统一过滤 `active = 1` |
| `version` 乐观锁 | 权限点编辑与授权关系更新携带版本号，避免并发覆盖；冲突返回 `40901` |
| 不做物理外键 | 沿用系统约定，服务内通过事务与校验保证 `role_id`、`permission_id` 合法，避免跨表删除阻塞 |
| 权限判断在业务服务执行 | 网关负责验签与身份头透传；各业务服务使用 `@AdminOnly` 做角色级校验 |

## 3. 模块结构

```text
auth
├── controller
│   ├── AuthController              注册、登录、退出、当前用户
│   ├── UserAdminController         用户分页、启停、角色分配
│   ├── RoleAdminController         角色列表、角色权限查询与授权
│   ├── PermissionAdminController   权限点分页、新增、编辑、启停
│   └── LoginLogAdminController     登录日志查询
├── internal
│   ├── InternalUserController      /internal/auth/users/{id}、批量查询、角色与权限
│   └── InternalPermissionController/internal/auth/users/{id}/permissions
├── service
│   ├── AuthService                 注册、登录、密码校验、登出
│   ├── UserService                 用户资料、状态、角色绑定
│   ├── RoleService                 角色查询、角色权限读写
│   ├── PermissionService           权限点维护、有效权限计算
│   ├── PermissionCacheService      权限缓存读写与失效
│   └── LoginLogService             登录日志
├── security
│   ├── JwtTokenIssuer              JWT 签发（写入 roles claim）
│   └── AuditPublisher              事务提交后发布 audit.log
├── mapper                          MyBatis-Plus Mapper（6 张表）
├── entity / dto / vo
└── config
```

| 类 | 关键职责 |
|---|---|
| `AuthController` | `/api/auth/register`、`/login`、`/logout`、`/me` |
| `UserAdminController` | 用户分页、启用/禁用、分配角色 |
| `RoleAdminController` | 角色列表、查询/保存角色权限 |
| `PermissionAdminController` | 权限点分页、新增、修改说明/启停 |
| `PermissionService` | 有效权限 SQL 计算、权限点合法性校验、版本冲突处理 |
| `PermissionCacheService` | 读写 `auth:user:perms:{userId}`，按角色/权限反查用户并删除缓存 |
| `JwtTokenIssuer` | 组装 `sub` / `username` / `roles` claims 并签发 HS256 JWT |
| `AuditPublisher` | 事务提交后发送 `audit.log` 事件 |

## 4. 接口设计

统一响应结构（来自 `music-common`）：

```json
{ "code": 0, "message": "success", "data": {}, "timestamp": 1797989280568 }
```

### 4.1 对外接口

| 方法   | 路径                   | 权限  | 说明                       |
| ---- | -------------------- | --- | ------------------------ |
| POST | `/api/auth/register` | 公开  | 注册普通用户，默认 USER 角色        |
| POST | `/api/auth/login`    | 公开  | 登录，返回 token、用户信息、角色与有效权限 |
| POST | `/api/auth/logout`   | 登录  | 注销当前会话                   |
| GET  | `/api/auth/me`       | 登录  | 当前用户资料、角色、有效权限           |
| PUT  | `/api/auth/me`       | 登录  | 修改昵称、头像、邮箱、手机号           |

**注册**

```json
// POST /api/auth/register
{ "username": "lijiulin", "password": "Passw0rd!", "nickname": "九霖", "email": "a@b.com" }
// 200
{ "code": 0, "message": "success", "data": { "userId": 1001, "username": "lijiulin", "nickname": "九霖" }, "timestamp": 1797989280568 }
```

校验：用户名 4–30 位字母数字下划线且唯一；密码 8–64 位，至少包含字母与数字；昵称 1–30 字符；邮箱格式合法（可空）。

**登录**

```json
// POST /api/auth/login
{ "username": "lijiulin", "password": "Passw0rd!" }
// 200
{
  "code": 0,
  "message": "success",
  "data": {
    "token": "xxxx-xxxx-xxxx",
    "user": {
      "id": 1001,
      "username": "lijiulin",
      "nickname": "九霖",
      "avatarUrl": null,
      "roles": ["FAN"],
      "permissions": ["catalog:read", "playlist:manage"]
    }
  },
  "timestamp": 1797989280568
}
```

登录响应中的 `permissions` 为按 2.2 节规则计算出的有效权限列表；`ADMIN` 登录时包含 `"*"`。

### 4.2 管理端接口

管理端接口统一要求管理权限：用户接口使用 `auth:user:read` / `auth:user:manage`，角色与授权接口使用 `auth:role:permission:manage`（`ADMIN` 通过 `*` 全部满足）。

| 方法    | 路径                                      | 权限点                           | 说明                    |
| ----- | --------------------------------------- | ----------------------------- | --------------------- |
| GET   | `/api/admin/users`                      | `auth:user:read`              | 用户分页（关键词、状态、角色筛选）     |
| PATCH | `/api/admin/users/{id}/status`          | `auth:user:manage`            | 启用 / 禁用（禁用联动 kickout） |
| PUT   | `/api/admin/users/{id}/roles`           | `auth:user:manage`            | 分配角色（USER/FAN/ADMIN）  |
| GET   | `/api/admin/roles`                      | `auth:role:permission:manage` | 角色列表（含权限数量）           |
| GET   | `/api/admin/permissions`                | `auth:permission:read`        | 权限点分页（关键字、模块、启用状态）    |
| POST  | `/api/admin/permissions`                | `auth:permission:manage`      | 新增权限点                 |
| PUT   | `/api/admin/permissions/{id}`           | `auth:permission:manage`      | 修改说明/启停（需 version）    |
| GET   | `/api/admin/roles/{roleId}/permissions` | `auth:role:permission:manage` | 查询角色已绑定权限             |
| PUT   | `/api/admin/roles/{roleId}/permissions` | `auth:role:permission:manage` | 全量覆盖角色权限绑定            |
| GET   | `/api/admin/login-logs`                 | `auth:loginlog:read`          | 登录日志分页查询              |

**新增权限点**

```json
// POST /api/admin/permissions
{
  "code": "social:comment:manage",
  "name": "管理评论",
  "module": "social",
  "description": "管理端删除/审核评论",
  "active": 1
}
// 200
{
  "code": 0, "message": "success",
  "data": { "id": 15, "code": "social:comment:manage", "name": "管理评论", "module": "social", "active": 1, "version": 0 },
  "timestamp": 1797989280568
}
```

校验：`code` 必填、长度 ≤64、格式 `^[a-z][a-z0-9]*(:[a-z][a-z0-9-]*){1,2}$` 或 `*`；`code` 已存在返回 `40007`；`module` 长度 ≤30。

**编辑/启停权限点**

```json
// PUT /api/admin/permissions/15
{
  "name": "管理评论",
  "description": "管理端评论审核与删除",
  "active": 0,
  "version": 2
}
// 200
{ "code": 0, "message": "success", "data": { "id": 15, "active": 0, "version": 3 }, "timestamp": 1797989280568 }
```

- `PUT` 不允许修改 `code`，传入的 `code` 与库中不一致返回 `40001`。
- `active` 从 1 改为 0 时，立即触发该权限关联用户的权限缓存失效；重新启用后恢复。
- `version` 必须等于数据库当前值，否则返回 `40901`。

**查询角色权限**

```json
// GET /api/admin/roles/2/permissions
{
  "code": 0, "message": "success",
  "data": {
    "roleId": 2,
    "roleCode": "FAN",
    "permissions": [
      { "id": 4, "code": "auth:permission:read", "name": "查看权限点", "module": "auth", "active": 1 }
    ]
  },
  "timestamp": 1797989280568
}
```

**全量覆盖角色权限**

```json
// PUT /api/admin/roles/2/permissions
{ "permissionIds": [4, 6, 8] }
// 200
{
  "code": 0, "message": "success",
  "data": { "roleId": 2, "permissionIds": [4, 6, 8], "effectiveCount": 3 },
  "timestamp": 1797989280568
}
```

处理规则：

1. 校验角色存在，且不是对 `ADMIN` 回收 `*`？——允许调整 `ADMIN` 的其他权限，但 `*` 权限的绑定保护为至少保留，或由业务规则禁止移除 `ADMIN` 的 `*` 以避免管理员失联；本系统约定禁止回收 `ADMIN` 的 `*`（返回 `40009`）。
2. 校验每个 `permissionId` 存在且 `active = 1`，启用状态校验不通过返回 `40006`；对已停用权限不应新增绑定，但停用前已有的绑定保留，重新启用后恢复。
3. 与现有绑定做 diff：新增绑定置 `active=1`；移除绑定置 `active=0`；不物理删除；每条发生变化的记录 `version + 1`。
4. 事务提交后，按角色反查 `sys_user_role` 得到受影响用户，删除其 `auth:user:perms:{userId}` 缓存，发布 `audit.log`。
5. 全程使用同一事务，任一步失败整体回滚。

**禁用用户**

```json
// PATCH /api/admin/users/1001/status
{ "status": 0 }
```

处理：更新 `sys_user.status=0` → 删除角色/权限缓存 → 递增 `music:auth:token-version:1001` 使旧令牌失效（验签时比对版本）→ 发布 `audit.log`。

**角色分配**

```json
// PUT /api/admin/users/1001/roles
{ "roleCodes": ["USER", "FAN"] }
```

处理：校验角色编码合法 → 事务内重建 `sys_user_role`（先删后插）→ 删除 `auth:user:roles:{userId}`、`auth:user:perms:{userId}` 缓存 → 发布 `audit.log`。

### 4.3 内部接口（不暴露网关）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/internal/auth/users/{id}` | 查询用户基础资料、状态、角色 |
| POST | `/internal/auth/users/batch` | 按 ID 列表批量查询（最多 100 个） |
| GET | `/internal/auth/users/{id}/roles` | 查询角色码列表 |
| GET | `/internal/auth/users/{id}/permissions` | 查询有效权限码列表（含 `*` 通配） |

```json
// GET /internal/auth/users/1001/permissions
{
  "code": 0, "message": "success",
  "data": {
    "userId": 1001,
    "status": 1,
    "roles": ["FAN"],
    "permissions": ["catalog:read", "playlist:manage"]
  },
  "timestamp": 1797989280568
}
```

内部接口由 `X-Internal-Token` 校验，不匹配返回 403；网关与业务服务不得向公网透出 `/internal/**`。

### 4.4 初始化权限点与授权矩阵

初始化脚本 [99_seed_auth_roles.sql](../code/infra/sql/99_seed_auth_roles.sql) 预置以下权限字典，默认仅 `ADMIN` 绑定 `*`：

| code | name | module | 说明 |
|---|---|---|---|
| `*` | 全部权限 | system | 仅授予系统管理员，通配所有权限点 |
| `auth:user:read` | 查看用户 | auth | 分页查询用户、查看用户角色 |
| `auth:user:manage` | 管理用户 | auth | 启用/禁用用户、分配角色 |
| `auth:permission:read` | 查看权限点 | auth | 查询权限点字典 |
| `auth:permission:manage` | 管理权限点 | auth | 新增、编辑、启停权限点 |
| `auth:role:permission:manage` | 配置角色权限 | auth | 角色授权与回收 |
| `auth:loginlog:read` | 查看登录日志 | auth | 查询登录日志 |
| `catalog:song:manage` | 管理歌曲 | catalog | 歌曲、歌词、音频上下架 |
| `catalog:meta:manage` | 管理歌手专辑标签 | catalog | 歌手、专辑、标签维护 |
| `playlist:manage` | 管理歌单 | playlist | 管理端歌单审核、下架与推荐位 |
| `social:report:handle` | 处理举报 | social | 举报审核与处置 |
| `audit:read` | 查看审计日志 | audit | 操作日志查询 |
| `recommend:manage` | 管理推荐配置 | recommend | 推荐批次、权重与策略管理 |

角色授权关系可在管理端 `/api/admin/roles/{roleId}/permissions` 动态维护；`FAN`、`USER` 初始不绑定额外权限点。

### 4.5 错误码

| 错误码 | 含义 |
|---|---|
| 40001 | 参数校验失败 / 非法字段 |
| 40002 | 用户名已存在 |
| 40003 | 用户名或密码错误 |
| 40004 | 用户已被禁用 |
| 40005 | 角色编码非法 |
| 40006 | 权限点不存在或已停用 |
| 40007 | 权限标识 code 已存在 |
| 40008 | 角色不存在 |
| 40009 | 禁止回收 ADMIN 的通配权限 `*` |
| 40901 | 乐观锁版本冲突，请刷新后重试 |
| 40101 | 未认证或凭证已失效 |
| 40301 | 无权限 |
| 40401 | 资源不存在 |

## 5. 核心流程

### 5.1 注册

1. 参数校验：用户名、密码、昵称格式。
2. 查询 `sys_user` 判断用户名唯一，存在则抛 `BizException(40002)`。
3. `BCryptPasswordEncoder.encode(password)` 生成哈希。
4. 事务：插入 `sys_user`（status=1）→ 查询 `sys_role` 中 `USER` → 插入 `sys_user_role`。
5. 返回用户基础信息（不含密码哈希）。

### 5.2 登录

1. 按用户名查询 `sys_user`，不存在或密码不匹配 → 写登录失败日志（result=0），返回 40003。
2. 用户 `status=0` → 写日志，返回 40004。
3. 签发 JWT（`sub`=userId、`username`、`roles`），无状态、不落库。
4. 更新 `last_login_at`，写 `sys_login_log`（result=1）。
5. 查询角色码与有效权限列表返回前端，并写入缓存。

```java
public LoginResp login(LoginReq req, String ip, String ua) {
    SysUser user = userMapper.selectByUsername(req.username());
    if (user == null || !encoder.matches(req.password(), user.getPasswordHash())) {
        loginLogService.record(null, req.username(), ip, ua, 0);
        throw new BizException(40003, "用户名或密码错误");
    }
    if (user.getStatus() == 0) {
        loginLogService.record(user.getId(), req.username(), ip, ua, 0);
        throw new BizException(40004, "用户已被禁用");
    }
        // 签发 JWT：sub=userId，roles 写入 claim
    userMapper.updateLastLoginAt(user.getId(), LocalDateTime.now());
    loginLogService.record(user.getId(), req.username(), ip, ua, 1);
    List<String> roles = roleService.roleCodesOf(user.getId());
    List<String> perms = permissionService.effectiveCodesOf(user.getId());
        String token = jwtUtil.createToken(user.getId(), user.getUsername(), roles);
        return new LoginResp(token, UserBrief.from(user, roles, perms));
}
```

### 5.3 身份与角色校验（JWT + Redis）

业务服务通过 `@AdminOnly` 做角色级校验：

```java
@AdminOnly
@PostMapping("/api/admin/catalog/songs")
public ApiResponse<Long> createSong(@RequestBody SongCreateReq req) { ... }
```

权限加载流程：

```text
业务服务 JwtAuthInterceptor
        │
        ├─ 1. 读取 Authorization: Bearer <token>
        ├─ 2. 用 music.jwt.secret 验签，校验 exp 与 iss
        ├─ 3. 解析 claims：sub(userId)、username、roles
        └─ 4. 接口标注 @AdminOnly 时校验 roles 含 ADMIN，否则返回 403
```

- 角色直接在签发时写入 token，请求期不查库；角色变更后旧 token 仍携带旧角色，需配合令牌版本号使其失效。
- 业务服务不依赖 auth 数据库，只依赖共享的 `music.jwt.secret` 与 Nacos 公共配置。
- 有效权限列表仍由 auth 计算并返回前端用于界面控制，暂不写入 token。

### 5.4 权限/角色变更与缓存失效

**场景 A：管理员修改用户角色**

1. 校验用户存在、角色编码均合法。
2. 事务内重建 `sys_user_role`。
3. 删除 `auth:user:roles:{userId}` 与 `auth:user:perms:{userId}`。
4. 发布 `audit.log`。
5. 下次请求 `StpInterface` 重新加载，立即生效；不强制踢下线，避免正常用户被登出。

**场景 B：管理员调整角色权限（`PUT /api/admin/roles/{roleId}/permissions`）**

1. 校验角色存在；若角色为 `ADMIN`，确保 `*` 权限仍被保留。
2. 校验待新增权限点均存在且 `active=1`。
3. 事务内对绑定关系做 diff：新增置 `active=1`，移除置 `active=0`，`version+1`。
4. 提交后按 `sys_user_role` 查询该角色下所有用户 ID，批量删除 `auth:user:perms:{uid}` 缓存。
5. 发布 `audit.log`（含角色、before/after permission codes）。

**场景 C：启用/停用权限点（`PUT /api/admin/permissions/{id}`）**

1. 校验 `version` 与数据库一致，否则返回 40901。
2. 若 `active` 发生变化：
   - 查询绑定该权限点的角色；
   - 再通过 `sys_user_role` 查询这些角色下的用户；
   - 删除这些用户的 `auth:user:perms:{uid}` 缓存。
3. 仅修改 `description` 时无需失效权限缓存，只需正常递增 `version`。
4. 发布 `audit.log`。

### 5.5 禁用与强制下线

```text
管理员请求禁用（auth:user:manage）
→ 更新 sys_user.status = 0
→ 删除 auth:user:roles:{userId}、auth:user:perms:{userId}
→ 递增 music:auth:token-version:{userId}，使旧令牌立即失效
→ 发布 audit.log 事件
→ 返回成功
```

### 5.6 登录日志与操作审计

- 登录成功/失败写 `sys_login_log`（失败时 user_id 可空）。
- 管理操作通过 AOP 或手动 `AuditPublisher.publish(...)` 在事务提交后发送 `audit.log`：

```json
{
  "messageId": "uuid",
  "routingKey": "audit.log",
  "occurredAt": "2026-12-23T12:00:00+08:00",
  "data": {
    "operatorId": 1,
    "operatorName": "admin",
    "roleCodes": "ADMIN",
    "action": "UPDATE_ROLE_PERMISSION",
    "targetType": "ROLE",
    "targetId": "2",
    "result": 1,
    "ip": "127.0.0.1",
    "detail": {
      "before": ["catalog:read"],
      "after": ["catalog:read", "playlist:manage"]
    }
  }
}
```

## 6. 数据模型与 ER

### 6.1 表清单

| 表 | 所属 | 关键字段 | 约束/索引 |
|---|---|---|---|
| `sys_user` | 用户 | id、username、password_hash、nickname、avatar_url、email、phone、status、last_login_at、created_at、updated_at | `uk_username(username)` |
| `sys_role` | 角色 | id、role_code、role_name、description、created_at | `uk_role_code(role_code)` |
| `sys_user_role` | 用户角色关联 | id、user_id、role_id、created_at | `uk_user_role(user_id, role_id)`、`idx_role_id(role_id)` |
| `sys_login_log` | 登录日志 | id、user_id、username、ip、user_agent、result、created_at | `idx_user_time(user_id, created_at)` |
| `sys_permission` | 权限点 | id、code、name、module、description、active、version、created_at、updated_at | `uk_code(code)`、`idx_module_active(module, active)` |
| `sys_role_permission` | 角色权限关联 | id、role_id、permission_id、active、version、created_at、updated_at | `uk_role_permission(role_id, permission_id)`、`idx_permission_id(permission_id)`、`idx_role_active(role_id, active)` |

ER 关系（逻辑外键）：

```text
sys_user 1 ── N sys_user_role N ── 1 sys_role
sys_role 1 ── N sys_role_permission N ── 1 sys_permission
sys_user 1 ── N sys_login_log（失败登录 user_id 可空）
```

### 6.2 DDL

```sql
CREATE DATABASE IF NOT EXISTS music_auth DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE music_auth;

CREATE TABLE sys_user (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '用户ID',
  username VARCHAR(50) NOT NULL COMMENT '登录名',
  password_hash VARCHAR(100) NOT NULL COMMENT 'BCrypt 哈希',
  nickname VARCHAR(50) NOT NULL DEFAULT '' COMMENT '昵称',
  avatar_url VARCHAR(255) NULL COMMENT '头像 URL/key',
  email VARCHAR(100) NULL,
  phone VARCHAR(20) NULL,
  status TINYINT NOT NULL DEFAULT 1 COMMENT '1正常 0禁用',
  last_login_at DATETIME NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表';

CREATE TABLE sys_role (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '角色ID',
  role_code VARCHAR(20) NOT NULL COMMENT '角色编码',
  role_name VARCHAR(50) NOT NULL COMMENT '角色名称',
  description VARCHAR(255) NULL COMMENT '说明',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_role_code (role_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色表';

CREATE TABLE sys_user_role (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '关联ID',
  user_id BIGINT NOT NULL COMMENT '用户ID',
  role_id BIGINT NOT NULL COMMENT '角色ID',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_user_role (user_id, role_id),
  KEY idx_role_id (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户角色关联';

CREATE TABLE sys_login_log (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '日志ID',
  user_id BIGINT NULL COMMENT '用户ID（失败时可为空）',
  username VARCHAR(50) NOT NULL COMMENT '登录名',
  ip VARCHAR(64) NULL COMMENT '客户端IP',
  user_agent VARCHAR(255) NULL COMMENT '浏览器UA',
  result TINYINT NOT NULL COMMENT '1成功 0失败',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_user_time (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='登录日志';

CREATE TABLE sys_permission (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '权限ID',
  code VARCHAR(64) NOT NULL COMMENT '权限标识：<domain>:<resource>:<action>，供权限下发与审计使用',
  name VARCHAR(50) NOT NULL COMMENT '权限名称（页面显示）',
  module VARCHAR(30) NOT NULL DEFAULT 'common' COMMENT '所属模块：auth/catalog/playlist/social/audit/recommend/system',
  description VARCHAR(255) NULL COMMENT '权限说明',
  active TINYINT NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  version INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_code (code),
  KEY idx_module_active (module, active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='权限点表';

CREATE TABLE sys_role_permission (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '关联ID',
  role_id BIGINT NOT NULL COMMENT '角色ID',
  permission_id BIGINT NOT NULL COMMENT '权限ID',
  active TINYINT NOT NULL DEFAULT 1 COMMENT '1有效 0回收/停用',
  version INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_role_permission (role_id, permission_id),
  KEY idx_permission_id (permission_id),
  KEY idx_role_active (role_id, active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色权限关联';
```

### 6.3 初始化数据

- 角色：`USER`、`FAN`、`ADMIN`。
- 权限点：按 4.4 节初始化 13 个权限点；`ADMIN` 绑定 `*`。
- 初始化脚本：[01_music_auth.sql](../code/infra/sql/01_music_auth.sql)、[99_seed_auth_roles.sql](../code/infra/sql/99_seed_auth_roles.sql)。
- 管理员账号初始密码由部署初始化脚本或首次启动任务通过 BCrypt 写入，禁止在 SQL 中存明文密码。

## 7. 缓存设计

| 缓存 | Key | 类型 | TTL | 说明 |
|---|---|---|---|---|
| 令牌版本 | `music:auth:token-version:{userId}` | String | 永久 | 递增后旧 JWT 立即失效，实现强制下线 |
| 用户角色缓存 | `auth:user:roles:{userId}` | Set / JSON | 30min + 0~5min 抖动 | 角色码集合；登录与 `/me` 可写入 |
| 用户有效权限缓存 | `auth:user:perms:{userId}` | Set / JSON | 30min + 0~5min 抖动 | 有效权限码集合，包含 `*`（如有）；空权限使用空集合哨兵 |

失效规则：

- 用户角色变更：删除 `auth:user:roles:{userId}` 与 `auth:user:perms:{userId}`。
- 角色权限变更：按角色反查用户，删除受影响用户的 `auth:user:perms:{userId}`。
- 权限点启停：按权限反查角色与用户，删除受影响用户的 `auth:user:perms:{userId}`；只改描述不失效。
- 禁用用户 / 强制下线：删除以上缓存并递增 `music:auth:token-version:{userId}`。
- 缓存不可用时 `StpInterface` 直接 Feign 查询 auth 内部接口，保证功能可用；仅性能下降，不影响正确性。

## 8. 配置

```yaml
server:
  port: 8081
  shutdown: graceful

spring:
  application:
    name: auth
  profiles:
    active: ${APP_ENV:dev}
  datasource:
    driver-class-name: com.mysql.cj.jdbc.Driver
    url: ${MYSQL_URL:jdbc:mysql://127.0.0.1:3306/music_auth?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true}
    username: ${MYSQL_USERNAME:music}
    password: ${MYSQL_PASSWORD:music}
  data:
    redis:
      host: ${REDIS_HOST:127.0.0.1}
      port: ${REDIS_PORT:6379}
      database: ${REDIS_DATABASE:0}

app:
  name: auth
  version: 1.0.0
  env: ${APP_ENV:dev}
  # auth 同时暴露 /api/auth/** 与 /api/admin/**，不启用全局单一路由前缀
  api:
    prefix: /

music:
  internal-token: ${INTERNAL_TOKEN:music-internal-dev-token}
  trace:
    dir: ${MUSIC_TRACE_DIR:./data/music-trace}
```

`application-dev.yml` 中通过 Nacos 导入 `music-common.yaml`（JWT、Redis、RabbitMQ、内部 Token 约定）与 `music-dev.yaml`（开发覆盖配置），连接地址：

```yaml
spring:
  config:
    import:
      - optional:nacos:music-common.yaml?group=${NACOS_GROUP:DEFAULT_GROUP}&refreshEnabled=true
      - optional:nacos:music-dev.yaml?group=${NACOS_GROUP:DEFAULT_GROUP}&refreshEnabled=true
  cloud:
    nacos:
      server-addr: ${NACOS_SERVER_ADDR:127.0.0.1:8848}
      discovery:
        server-addr: ${NACOS_SERVER_ADDR:127.0.0.1:8848}
      config:
        server-addr: ${NACOS_SERVER_ADDR:127.0.0.1:8848}
        file-extension: yaml
```

## 9. 事务、安全与异常

- **注册**：`sys_user` 与 `sys_user_role` 插入在同一 `@Transactional` 中；用户名唯一冲突捕获 `DuplicateKeyException` 转 40002。
- **角色分配**：`sys_user_role` 重建与用户角色/权限缓存删除顺序：先提交数据库事务，再删除缓存（或事务同步回调中删除），避免并发读把旧数据再次写回缓存。
- **角色权限保存**：校验权限点合法性、`ADMIN` 的 `*` 保护、diff 更新 `active/version`、回查受影响用户并删除缓存、发布审计均在服务层清晰分层；缓存删除放在事务提交后（`TransactionSynchronization.afterCommit`）。
- **乐观锁**：`sys_permission.version`、`sys_role_permission.version` 由 MyBatis-Plus `@Version` 或显式 `WHERE id=? AND version=?` 更新；影响行数为 0 返回 40901。
- **禁用用户**：更新状态后再 `kickout`；若 kickout 失败记录日志，不阻塞主流程（会话仍会在过期后失效）。
- **密码安全**：仅存 BCrypt 哈希；日志、审计事件中脱敏；不记录明文密码。
- **参数校验**：使用 `@Valid` + Bean Validation；字符串去首尾空格并限制长度；权限 code 正则校验。
- **防越权**：网关剥离外部传入的 `X-User-Id`、`X-Role`、`X-Internal-Token`、`X-Trace-Id` 后再注入可信值；业务服务不信任客户端直接传来的身份头。
- **内部接口**：校验 `X-Internal-Token`，不匹配返回 403。
- **空权限处理**：空权限列表可正常返回；不要因缓存空值误判为缓存未命中。

## 10. 测试要点

| 场景 | 预期 |
|---|---|
| 正常注册 | 返回 userId，数据库有 user 与 USER 角色关联 |
| 重复用户名注册 | 40002 |
| 错误密码登录 | 40003，记录失败登录日志 |
| 禁用用户登录 | 40004 |
| 登录后返回角色与权限 | ADMIN 返回 `*`，普通用户返回实际绑定权限 |
| 管理员访问受保护接口 | 拥有 `*` 或对应权限点时通过 |
| 普通用户访问 `auth:permission:manage` 接口 | 403 |
| 新增权限点 | 成功后可用于角色授权；重复 code 返回 40007 |
| 编辑权限点版本号不匹配 | 40901，不覆盖数据 |
| 停用权限点 | 已绑定角色用户的有效权限立即不再包含该 code；重新启用后恢复 |
| 角色权限修改 | 新增/回收通过 `active` 生效，`version+1`；受影响用户缓存被删除 |
| 角色权限覆盖后再次查询 | 与请求的 `permissionIds` 一致；历史绑定保留为 `active=0` |
| 尝试回收 ADMIN 的 `*` | 40009 |
| 用户角色变更 | 有效角色、权限立即变化；缓存正确失效 |
| 管理员禁用在线用户 | 旧 token 立即返回 401 |
| 内部权限接口无 Token | 403 |
| 批量查询用户 | 最多 100 个，返回状态、角色，不返回密码哈希 |

## 11. 启动与协作

- 依赖：MySQL、Redis、RabbitMQ（发布审计日志；异步，可不阻塞启动）。
- 初始化顺序：`00_init_databases_and_user.sql` → `01_music_auth.sql` → `99_seed_auth_roles.sql`。
- 启动前确认 Nacos 已启动（主端口 8848，控制台 8850）并已导入 `music-common.yaml`、`music-dev.yaml`。
- 服务名为 `auth`，注册到 Nacos 的实例名为 `auth`。
- 被其他服务调用：Feign 查询用户资料、角色与有效权限；auth 不主动调用其他业务服务。
- 权限校验约定：业务服务使用 `@AdminOnly` 做角色级校验；权限点字典保留，接口级细粒度校验后续通过令牌内 perms 扩展；网关暂不配置路由级权限规则，待各业务服务开发测试完成后再统一接入。
> **实现状态**：JWT 签发（含 `roles` claim）、业务服务验签与 `@AdminOnly` 角色校验已落地；令牌版本号强制下线为设计预留，尚未接入 Redis 比对。

