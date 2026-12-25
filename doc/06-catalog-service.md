# catalog-service 实现方案与设计文档

> 端口：8085 ｜ 独立库：`music_catalog` ｜ 技术：Spring Boot 3 + MyBatis-Plus + Redis + file-service Feign
> 定位：曲库管理中心，维护歌手、专辑、歌曲、标签、歌词、音源状态与授权信息

## 1. 服务定位与边界

**负责**

- 歌曲、专辑、歌手、曲风/语种/场景标签、歌词的查询与管理
- 歌曲上下架、音源状态、授权信息（`license_type` 等）维护
- 管理端曲库维护接口（ADMIN）
- 为推荐、搜索、统计提供内部批量接口（曲目特征、元数据）
- 曲库变更后发布 `catalog.song.changed` 事件，驱动 ES 索引同步与推荐特征失效
- 上传音频、封面时调用 file-service（不直接操作 MinIO）

**不负责**

- 不存文件二进制，不签发预签名 URL（file-service 负责）
- 不做搜索（search-service 负责 ES 索引）
- 不做用户、歌单、推荐计算

**上下游关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 上游 | gateway-service；管理端 music-admin | `/api/catalog/**`、`/api/admin/catalog/**` |
| 上游（内部） | search、recommend、behavior、stats、playlist | Feign 查询歌曲/歌手/标签/歌词 |
| 下游 | MySQL `music_catalog`、Redis、file-service、RabbitMQ | 7 张表、缓存、上传、事件 |

![catalog-service 架构与数据流图](./diagrams/06-catalog-service.png)

## 2. 模块结构

```
catalog-service
├── controller
│   ├── SongController / ArtistController       公开查询
│   └── AdminCatalogController                  管理端曲库维护
├── internal/InternalCatalogController          /internal/catalog/**
├── service
│   ├── SongService / ArtistService / AlbumService
│   ├── TagService / LyricService
│   ├── SongFeatureService                      曲目特征聚合（供推荐）
│   └── CatalogEventPublisher                   发布 catalog.song.changed
├── mapper                                      7 张表 Mapper
├── feign/FileFeignClient / FileServiceClient
├── entity / dto
└── config
```

| 类 | 职责 |
|---|---|
| `SongController` | 歌曲详情、列表、歌词、标签、歌手聚合返回 |
| `AdminCatalogController` | 歌曲/专辑/歌手/标签/歌词增删改、上下架、授权信息维护 |
| `SongService` | 曲库 CRUD、状态校验、标签与歌手关联保存 |
| `SongFeatureService` | 按歌曲聚合曲风、歌手、年代、BPM、时长，供推荐/统计内部查询 |
| `CatalogEventPublisher` | 在事务提交后发布 `catalog.song.changed` |

## 3. 接口设计

### 3.1 对外查询接口（公开只读为主）

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/catalog/songs/{id}` | 公开 | 歌曲详情（含歌手、专辑、标签、歌词、封面 key） |
| GET | `/api/catalog/songs` | 公开 | 分页列表；支持 `keyword`、`tagId`、`artistId`、`year` |
| GET | `/api/catalog/songs/{id}/lyrics` | 公开 | 歌词行列表（按 `line_no` 排序） |
| GET | `/api/catalog/artists/{id}` | 公开 | 歌手详情与其歌曲 |
| GET | `/api/catalog/artists` | 公开 | 歌手列表 |
| GET | `/api/catalog/albums/{id}` | 公开 | 专辑详情与曲目 |
| GET | `/api/catalog/tags` | 公开 | 标签列表（可按 `type` 过滤） |

**歌曲详情响应**

```json
{
  "code": 0, "data": {
    "id": 101, "title": "日光回声", "albumId": 11, "albumTitle": "晴天放映室",
    "coverObjectKey": "covers/2026/12/xxx.jpg",
    "audioObjectKey": "songs/2026/12/xxx.mp3",
    "audioStatus": "NORMAL", "durationSec": 68, "bpm": 112, "releaseYear": 2024,
    "status": 1,
    "artists": [{ "id": 1, "name": "KAIRO", "role": "MAIN" }],
    "tags": [{ "id": 3, "name": "民谣", "type": "GENRE" }],
    "lyrics": [[0, "第一句"], [4.3, "第二句"]],
    "license": { "type": "CC0", "sourceUrl": "https://example.com/license", "note": "样本音频" }
  }
}
```

> 前端拿到 `audioObjectKey` 后调用 file-service `/api/files/presign` 获取播放地址；`audioStatus=UNAVAILABLE` 时前端禁用播放。

### 3.2 管理端接口（ADMIN）

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/admin/catalog/songs` | 新建歌曲（含歌手关联、标签、歌词、授权信息） |
| PUT | `/api/admin/catalog/songs/{id}` | 编辑歌曲信息 |
| PATCH | `/api/admin/catalog/songs/{id}/status` | 上架 / 下架 |
| PATCH | `/api/admin/catalog/songs/{id}/audio-status` | 设置音源可用状态 |
| DELETE | `/api/admin/catalog/songs/{id}` | 下架/删除（建议逻辑下架，保留历史引用） |
| PUT | `/api/admin/catalog/songs/{id}/lyrics` | 覆盖保存歌词行 |
| POST/PUT/DELETE | `/api/admin/catalog/artists/**` | 歌手维护 |
| POST/PUT/DELETE | `/api/admin/catalog/albums/**` | 专辑维护 |
| POST/PUT/DELETE | `/api/admin/catalog/tags/**` | 标签维护 |

**新建歌曲请求示例**

```json
{
  "title": "日光回声", "albumId": 11,
  "coverObjectKey": "covers/2026/12/xxx.jpg",
  "audioObjectKey": "songs/2026/12/xxx.mp3",
  "audioStatus": "NORMAL", "durationSec": 68, "bpm": 112, "releaseYear": 2024,
  "licenseType": "CC0", "licenseSourceUrl": "https://example.com/license", "licenseNote": "样本音频",
  "artistIds": [{ "artistId": 1, "role": "MAIN" }],
  "tagIds": [3, 8],
  "lyrics": [[0, "第一句"], [4.3, "第二句"]]
}
```

### 3.3 内部接口（`/internal/catalog/**`）

| 方法 | 路径 | 调用方 | 说明 |
|---|---|---|---|
| POST | `/internal/catalog/songs/batch` | recommend、stats、playlist | 按 ID 批量查歌曲元数据（最多 200） |
| GET | `/internal/catalog/songs/{id}/feature` | recommend、behavior | 单曲特征（标签、歌手、年代、时长） |
| POST | `/internal/catalog/songs/features` | recommend | 批量曲目特征（用于歌单内容向量） |
| GET | `/internal/catalog/songs/search-export` | search-service | 全量/增量数据导出用于索引重建 |

**批量元数据响应**

```json
{
  "code": 0, "data": [
    {
      "id": 101, "title": "日光回声", "durationSec": 68, "bpm": 112, "releaseYear": 2024,
      "audioStatus": "NORMAL", "status": 1,
      "artistIds": [1], "artistNames": ["KAIRO"],
      "genres": ["民谣"], "tags": ["民谣", "学习"],
      "coverObjectKey": "covers/2026/12/xxx.jpg"
    }
  ]
}
```

### 3.4 错误码

| 错误码 | 含义 |
|---|---|
| 40001 | 参数错误（缺标题、非法年份等） |
| 40401 | 歌曲/歌手/专辑不存在 |
| 40901 | 歌曲名重复或关联数据冲突 |
| 40301 | 非 ADMIN 修改曲库 |

## 4. 核心流程

### 4.1 歌曲详情查询（含缓存）

1. 接收 `/api/catalog/songs/{id}`。
2. 读取 Redis `cache:catalog:song:{id}`，命中直接返回。
3. 未命中：查询 `song` → `song_artist` + `artist` → `song_tag` + `tag` → `lyric` → 组装 DTO。
4. 若 `status=0`（下架），对普通用户返回 40401；管理员可查看。
5. 写入缓存（TTL 30 分钟），返回歌曲详情。

### 4.2 管理端编辑与事件发布

1. 网关校验 ADMIN，服务内 `@AdminOnly` 二次校验。
2. 校验参数：标题非空、年份合理、`audioObjectKey` 对应文件存在（可选调用 file-service 校验）。
3. 事务内更新 `song`、重建 `song_artist` / `song_tag`、覆盖 `lyric`（若提供）。
4. 事务提交后：
   - 删除 Redis `cache:catalog:song:{id}` 与相关列表缓存；
   - 发布 `catalog.song.changed`（`songId`、`changeType`、发生时间）；
   - 发布 `audit.log`（操作人、对象、变更摘要）。
5. 返回最新歌曲详情。

```java
@Transactional(rollbackFor = Exception.class)
public SongDetailResp updateSong(Long id, UpdateSongReq req, Long operatorId) {
    Song exist = songMapper.selectById(id);
    if (exist == null) throw new BizException(40401, "歌曲不存在");
    songMapper.updateById(req.toEntity(id));
    if (req.artistIds() != null) { songArtistMapper.deleteBySongId(id); songArtistMapper.batchInsert(id, req.artistIds()); }
    if (req.tagIds() != null) { songTagMapper.deleteBySongId(id); songTagMapper.batchInsert(id, req.tagIds()); }
    if (req.lyrics() != null) { lyricMapper.deleteBySongId(id); lyricMapper.batchInsert(id, req.lyrics()); }

    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override public void afterCommit() {
            cacheService.evictSong(id);
            eventPublisher.publishSongChanged(id, "UPDATED"); // catalog.song.changed
            auditPublisher.publish("UPDATE_SONG", "SONG", id, operatorId, req);
        }
    });
    return getDetailForAdmin(id);
}
```

### 4.3 音频上传与播放配合

- 管理端先调 file-service 上传音频/封面，拿到 `audioObjectKey`、`coverObjectKey`。
- 保存歌曲时写入对象的 key；查询详情时只返回 key，不返回临时 URL。
- 前端播放前调用 file-service `/api/files/presign`（或 service 内部拼装）获取 1 小时有效 URL。
- 音频上传时可填写授权字段：`licenseType`（CC0 / CC_BY / AUTHORIZED / OWN）、`licenseSourceUrl`、`licenseNote`，满足开题 2.8 的授权记录要求。

### 4.4 歌词数据

- 按行存入 `lyric` 表（`line_no`、`start_sec`、`content`）。
- 对外返回 `[[startSec, content], ...]` 形式的升序数组，供前端歌词同步与点击跳转。
- 纯音乐可存空歌词或通过 `instrumental` 标记（可在 `song` 扩展字段或 DTO 判断）。

## 5. 数据模型（`music_catalog`）

| 表 | 说明 | 关键字段 |
|---|---|---|
| `artist` | 歌手 | id、name、avatar_url、bio、region、created_at |
| `album` | 专辑 | id、title、artist_id、cover_object_key、release_year、created_at |
| `song` | 歌曲 | id、title、album_id、cover_object_key、audio_object_key、audio_status、duration_sec、bpm、release_year、license_type、license_source_url、license_note、status、created_at、updated_at |
| `song_artist` | 歌曲-歌手 | id、song_id、artist_id、role(MAIN/FEATURED)、uk(song_id, artist_id) |
| `tag` | 标签 | id、name、type(GENRE/LANGUAGE/SCENE)、uk(name, type) |
| `song_tag` | 歌曲-标签 | id、song_id、tag_id、uk(song_id, tag_id) |
| `lyric` | 歌词行 | id、song_id、line_no、start_sec、content、uk(song_id, line_no) |

```sql
CREATE DATABASE IF NOT EXISTS music_catalog DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE music_catalog;

CREATE TABLE song (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  title VARCHAR(150) NOT NULL,
  album_id BIGINT NULL,
  cover_object_key VARCHAR(255) NULL,
  audio_object_key VARCHAR(255) NULL,
  audio_status VARCHAR(20) NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL/UNAVAILABLE',
  duration_sec INT NOT NULL DEFAULT 0,
  bpm SMALLINT NULL,
  release_year SMALLINT NULL,
  license_type VARCHAR(20) NULL COMMENT 'CC0/CC_BY/AUTHORIZED/OWN',
  license_source_url VARCHAR(500) NULL,
  license_note VARCHAR(255) NULL,
  status TINYINT NOT NULL DEFAULT 1 COMMENT '1上架 0下架',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_album (album_id),
  KEY idx_status_year (status, release_year),
  KEY idx_title (title)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='歌曲';

CREATE TABLE song_artist (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  song_id BIGINT NOT NULL,
  artist_id BIGINT NOT NULL,
  role VARCHAR(20) NOT NULL DEFAULT 'MAIN',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_song_artist (song_id, artist_id),
  KEY idx_artist (artist_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='歌曲-歌手关联';

CREATE TABLE song_tag (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  song_id BIGINT NOT NULL,
  tag_id BIGINT NOT NULL,
  UNIQUE KEY uk_song_tag (song_id, tag_id),
  KEY idx_tag (tag_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='歌曲-标签关联';

CREATE TABLE lyric (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  song_id BIGINT NOT NULL,
  line_no INT NOT NULL,
  start_sec DECIMAL(8,2) NOT NULL,
  content VARCHAR(500) NOT NULL,
  UNIQUE KEY uk_song_line (song_id, line_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='歌词行';

-- artist / album / tag 表按总方案字段建表
```

## 6. 缓存与消息

### 6.1 Redis

| Key | 用途 | TTL |
|---|---|---|
| `cache:catalog:song:{songId}` | 歌曲详情（含歌手/标签/歌词） | 30 分钟 |
| `cache:catalog:tags` | 标签列表 | 1 小时（标签变更删除） |
| `cache:catalog:artist:{id}` | 歌手详情 | 30 分钟 |

缓存一致性：写操作提交后删除对应 key；下一次读取回源重建。列表/搜索类查询用 DB/ES，不做大范围缓存。

### 6.2 发布事件 `catalog.song.changed`

```json
{
  "messageId": "uuid", "routingKey": "catalog.song.changed",
  "occurredAt": "2026-12-22T12:00:00+08:00", "version": 1,
  "data": { "songId": 101, "changeType": "UPDATED", "status": 1 }
}
```

- `changeType`：`CREATED` / `UPDATED` / `STATUS_CHANGED` / `DELETED` / `AUDIO_STATUS_CHANGED`
- 消费者：search-service（重建该歌曲 ES 文档）、recommend-service（失效歌曲/歌单特征缓存）
- 事件在数据库事务提交后发送，避免消费方回查不到最新数据。

## 7. 配置示例

```yaml
server:
  port: 8085
spring:
  application:
    name: catalog-service
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/music_catalog?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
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
  catalog:
    cache-song-ttl: 30m
```

## 8. 权限、事务与关键约束

- 查询接口公开；写接口仅 ADMIN（网关 + 服务双重校验）。
- 曲库写操作必须走事务；事务提交后才清缓存与发事件。
- 下架歌曲不能再出现在推荐、搜索与普通用户查询中；已存在歌单/历史中保留引用。
- 音频与封面只存对象 key，不允许前端直接传外部 URL 覆盖（防止 XSS/盗链）。
- `audio_status=UNAVAILABLE` 时内部接口仍需返回元数据，便于统计/推荐过滤可播放曲目。
- 标签、歌手、发行年代需完整维护，否则推荐内容路特征不准确。

## 9. 测试要点

| 场景 | 预期 |
|---|---|
| 查询歌曲详情 | 返回歌手、标签、歌词、授权信息、对象 key |
| 第二次查询同一歌曲 | 命中 Redis 缓存（可观测缓存命中） |
| 管理端新建歌曲（无音频 key） | 参数校验失败或按规则允许占位 |
| 普通用户调用新建/编辑接口 | 403 |
| 编辑歌曲后 | Redis 缓存删除，`catalog.song.changed` 事件发布 |
| 下架歌曲 | 普通用户查询 404，搜索/推荐不返回 |
| 内部批量查询超过 200 个 ID | 40001 或截断提示 |
| 事务失败 | 不发事件、不产生脏缓存 |

## 10. 启动与协作

- 依赖：MySQL、Redis、RabbitMQ、file-service（仅在调用上传/预签名时需要）。
- 被依赖：playlist-service（校验歌曲存在）、search-service、recommend-service、stats-service、behavior-service。
- 本地启动：`-Xms96m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`。
