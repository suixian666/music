# file-service 实现方案与设计文档

> 端口：8083 ｜ 独立库：`music_file` ｜ 技术：Spring Boot 3 + MinIO Java SDK + MyBatis-Plus
> 定位：统一文件上传与访问入口，管理音频、封面、头像等对象存储资源

## 1. 服务定位与边界

**负责**

- 图片公开桶（`music-cover`、`music-avatar`）上传，返回 `/media/**` 访问路径
- 音频私有桶（`music-audio`）上传，返回对象 key；播放时签发限时预签名 URL
- 校验文件大小、MIME 类型、业务类型（`biz_type`）
- 记录 `file_object` 元数据（bucket、key、原始名、大小、上传人）
- 提供删除接口（仅 ADMIN），删除对象与记录（或软删除）
- 供 catalog / playlist / auth 等服务通过内部接口调用

**不负责**

- 不做曲库业务字段维护（catalog-service 负责）
- 不做音频转码、歌词处理（可选后续扩展）
- 不做公开媒体的动态鉴权（公开桶由 Nginx 反代直接提供）

**上下游关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 上游 | gateway-service | `/api/files/**`、`/api/admin/files/**` |
| 上游（内部） | catalog、playlist、auth | Feign 上传、预签名、删除 |
| 下游 | MySQL `music_file` | `file_object` |
| 下游 | MinIO | 3 个 bucket |
| 下游（部署） | Nginx | `/media/**` 反代到 MinIO 公开桶 |

![file-service 架构与数据流图](./diagrams/04-file-service.png)

## 2. 模块结构与 MinIO 规划

```
file-service
├── controller
│   ├── FileController            上传、预签名、查询
│   └── AdminFileController       删除、文件列表（ADMIN）
├── internal/InternalFileController   /internal/files/**
├── service
│   ├── FileService               业务编排、校验、元数据落库
│   └── MinioTemplate             MinIO SDK 封装
├── mapper/FileObjectMapper
├── entity/FileObject
└── config/MinioConfig             MinioClient、桶初始化
```

| bucket | 访问策略 | 用途 | 访问方式 |
|---|---|---|---|
| `music-audio` | 私有 | 歌曲音频 | file-service 签发 1 小时预签名 URL，支持 Range |
| `music-cover` | 公开读 | 歌曲/专辑/歌单封面、推荐图 | `/media/music-cover/{objectKey}` |
| `music-avatar` | 公开读 | 用户/歌手头像 | `/media/music-avatar/{objectKey}` |

对象 key 规则：

```
{业务前缀}/{yyyy}/{MM}/{uuid}.{ext}
示例：songs/2026/12/9f3a1c2e-xxxx.mp3
      covers/2026/12/3a1c8b2d-xxxx.jpg
```

## 3. 接口设计

### 3.1 对外接口

| 方法     | 路径                      | 权限          | 说明                                   |
| ------ | ----------------------- | ----------- | ------------------------------------ |
| POST   | `/api/files/upload`     | 登录          | 上传图片（封面/头像/海报），`multipart/form-data` |
| POST   | `/api/files/audio`      | FAN / ADMIN | 上传音频；管理端使用 ADMIN                     |
| GET    | `/api/files/presign`    | 登录          | 按 `fileId` 或 `objectKey` 获取音频预签名 URL |
| GET    | `/api/files/{id}`       | 登录          | 查询文件元数据                              |
| DELETE | `/api/admin/files/{id}` | ADMIN       | 删除对象与文件记录                            |
| GET    | `/api/admin/files`      | ADMIN       | 文件分页查询（按 bucket、biz_type、上传人）        |

**上传图片**

```
POST /api/files/upload
Content-Type: multipart/form-data
file=@cover.jpg
bizType=COVER          # COVER / AVATAR / POSTER
bizId=                            # 可选：关联业务ID
```

```json
{
  "code": 0, "data": {
    "id": 501, "bucket": "music-cover", "objectKey": "covers/2026/12/xxx.jpg",
    "url": "/media/music-cover/covers/2026/12/xxx.jpg",
    "originalName": "cover.jpg", "contentType": "image/jpeg", "sizeBytes": 182734
  }
}
```

**上传音频**

```
POST /api/files/audio
Content-Type: multipart/form-data
file=@song.mp3
```

```json
{
  "code": 0, "data": {
    "id": 601, "bucket": "music-audio", "objectKey": "songs/2026/12/xxx.mp3",
    "originalName": "song.mp3", "contentType": "audio/mpeg", "sizeBytes": 5242880
  }
}
```

**获取预签名 URL**

`GET /api/files/presign?fileId=601` 或 `?objectKey=songs/2026/12/xxx.mp3`

```json
{
  "code": 0,
  "data": {
    "url": "http://127.0.0.1:9000/music-audio/songs/2026/12/xxx.mp3?X-Amz-...&X-Amz-Expires=3600",
    "expireAt": "2026-12-22T13:00:00+08:00"
  }
}
```

### 3.2 内部接口（不暴露网关）

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/internal/files/upload` | 服务间代上传（业务服务传文件流或由前端直传） |
| GET | `/internal/files/presign` | 按 key 批量获取预签名 URL（推荐、歌单详情用） |
| DELETE | `/internal/files/{id}` | 业务资源删除时清理文件 |

请求头携带 `X-Internal-Token`。

### 3.3 校验与错误码

| 类型 | 规则 |
|---|---|
| 图片 | jpg / jpeg / png / webp；单文件 ≤ 5MB；通过文件头魔数 + Content-Type 双重校验 |
| 音频 | mp3 / wav / aac / m4a；单文件 ≤ 50MB（可配置） |
| 文件名 | 不使用原始文件名作为对象 key，避免路径穿越与重名 |

| 错误码 | 含义 |
|---|---|
| 40001 | 文件为空或参数缺失 |
| 40002 | 不支持的文件类型 |
| 40003 | 文件大小超出限制 |
| 40401 | 文件记录不存在 |
| 50201 | MinIO 上传/预签名失败 |

## 4. 核心流程

### 4.1 上传

1. 校验登录态与业务权限（音频上传要求 FAN/ADMIN）。
2. 根据 `bizType` 确定 bucket 与 key 前缀；校验 MIME 与文件大小。
3. 生成 `objectKey = {prefix}/{yyyy}/{MM}/{uuid}.{ext}`。
4. `MinioTemplate.putObject(bucket, objectKey, stream, size, contentType)` 上传。
5. 写入 `file_object` 表。
6. 返回：公开桶返回 `/media/{bucket}/{objectKey}`；私有桶返回 `objectKey`。

```java
public UploadResp upload(MultipartFile file, String bizType, Long uploaderId) {
    MediaRule rule = MediaRule.of(bizType); // 校验 bizType 合法
    String ext = FilenameUtils.getExtension(file.getOriginalFilename());
    if (!rule.allowedExt().contains(ext.toLowerCase())) throw new BizException(40002, "不支持的文件类型");
    if (file.getSize() > rule.maxSize()) throw new BizException(40003, "文件大小超出限制");
    String objectKey = rule.prefix() + "/" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy/MM"))
            + "/" + UUID.randomUUID() + "." + ext;
    minioTemplate.putObject(rule.bucket(), objectKey, file);
    FileObject record = fileObjectMapper.insert(...);
    String url = rule.isPublic() ? "/media/" + rule.bucket() + "/" + objectKey : null;
    return new UploadResp(record.getId(), rule.bucket(), objectKey, url, file.getSize());
}
```

### 4.2 音频播放与预签名

1. catalog-service 详情接口返回 `audioObjectKey`，不返回永久 URL。
2. 前端调用 `GET /api/files/presign?fileId=...`（或直接带 `objectKey`）。
3. file-service 生成 1 小时有效预签名 URL，返回前端。
4. 音频播放器使用该 URL，MinIO 支持 HTTP Range，实现进度条拖动。
5. URL 过期后前端再次请求预签名；播放事件中的有效时长由前端上报给 behavior-service。

### 4.3 删除

- ADMIN 调用删除接口：先删除 MinIO 对象，再将 `file_object` 记录删除（或记录 `deleted_at`）。
- 业务服务下架/删除歌曲前先校验引用或调用内部删除接口；删除失败记录日志并返回错误，避免出现“有记录无文件/有文件无记录”。

### 4.4 Nginx 反代公开桶

```nginx
location /media/ {
    proxy_pass http://127.0.0.1:9000/;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_buffering off;
    client_max_body_size 0;
}
```

- 公开桶设置匿名只读 policy（或通过 `mc anonymous set download`）；
- `music-audio` 保持私有，禁止匿名读取，仅预签名 URL 可访问。

## 5. 数据模型（`music_file`）

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT PK | 主键 |
| bucket | VARCHAR(64) | 桶名 |
| object_key | VARCHAR(255) | 对象 key |
| original_name | VARCHAR(255) | 原始文件名 |
| content_type | VARCHAR(100) | MIME |
| size_bytes | BIGINT | 大小 |
| uploader_id | BIGINT | 上传人 ID |
| biz_type | VARCHAR(20) | COVER / AUDIO / AVATAR / POSTER |
| created_at | DATETIME | 上传时间 |

```sql
CREATE DATABASE IF NOT EXISTS music_file DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE music_file;

CREATE TABLE file_object (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  bucket VARCHAR(64) NOT NULL,
  object_key VARCHAR(255) NOT NULL,
  original_name VARCHAR(255) NULL,
  content_type VARCHAR(100) NULL,
  size_bytes BIGINT NOT NULL DEFAULT 0,
  uploader_id BIGINT NULL,
  biz_type VARCHAR(20) NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_bucket_key (bucket, object_key),
  KEY idx_uploader (uploader_id),
  KEY idx_biz (biz_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文件对象记录';
```

## 6. 配置示例

```yaml
server:
  port: 8083
spring:
  application:
    name: file-service
  servlet:
    multipart:
      max-file-size: 50MB
      max-request-size: 60MB
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/music_file?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
    username: root
    password: ${MYSQL_PASSWORD}
minio:
  endpoint: http://127.0.0.1:9000
  access-key: minioadmin
  secret-key: minioadmin
  buckets:
    audio: music-audio
    cover: music-cover
    avatar: music-avatar
  presign-expire-seconds: 3600
  public-base-url: http://127.0.0.1:8080/media   # 本地可用 Nginx 端口
music:
  internal-token: ${INTERNAL_TOKEN}
```

启动时 `MinioConfig` 检测并创建 3 个 bucket，为 `music-cover`、`music-avatar` 设置匿名只读策略（本地开发；生产按实际配置）。

## 7. 安全与关键约束

1. 所有 bucket 名称与 key 前缀由服务端配置决定，不能由前端直接指定 bucket，防止越权访问。
2. 校验文件魔数：仅凭扩展名或 Content-Type 不可靠，避免上传伪装脚本文件。
3. 预签名 URL 有效期 1 小时，不落库、不返回永久公开链接。
4. 删除、批量查询接口限制 ADMIN；普通上传要求登录并限制业务类型。
5. 日志不打印 MinIO SecretKey、预签名 URL 完整签名参数。

## 8. 测试要点

| 场景 | 预期 |
|---|---|
| 上传 jpg 封面 | 返回 `objectKey` 与 `/media/music-cover/...` 路径，可通过 Nginx 访问 |
| 上传 mp3 音频 | 存入 `music-audio`，返回对象 key |
| 伪造 .exe 改名为 .jpg | 文件头校验失败，返回 40002 |
| 上传超限文件 | 返回 40003 |
| 获取预签名 URL 并播放 | 可访问且支持 Range；1 小时后失效 |
| USER 调用音频上传 | 403 |
| ADMIN 删除文件 | MinIO 对象与记录均删除 |
| 内部接口无 `X-Internal-Token` | 403 |
| MinIO 不可用 | 返回 50201 并记录错误日志 |

## 9. 启动与协作

- 依赖：MySQL、MinIO（Nginx 可选，用于 `/media/**` 访问）。
- 启动顺序：MinIO → file-service；其他业务服务启动后即可通过 Feign 调用内部接口。
- 本地运行参数：`-Xms96m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`。
