# search-service 实现方案与设计文档

> 端口：8087 ｜ 数据库：无 MySQL（Elasticsearch 8）｜ 技术：Spring Boot 3 + Elasticsearch Java Client + RabbitMQ
> 定位：全文检索服务，维护歌曲、歌单、歌手 ES 索引，提供关键词检索与索引重建能力

## 1. 服务定位与边界

**负责**

- 提供 `/api/search` 关键词检索：歌曲、歌单、歌手（可扩展话题）
- 维护 ES 索引：`song_v1`、`playlist_v1`、`artist_v1` 及别名
- 消费 RabbitMQ 增量事件更新/删除文档
- 提供全量重建索引接口（管理端触发）
- ES 异常时的降级策略与错误提示

**不负责**

- 不保存业务主数据（业务数据在 catalog / playlist 等库中）
- 不提供写业务数据接口
- 不负责推荐排序（推荐在 recommend-service）

**上下游关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 上游 | gateway-service、C 端、管理端 | `/api/search/**`、`/api/admin/search/**` |
| 下游 | Elasticsearch 8 | 全文索引与检索 |
| 事件源 | catalog-service、playlist-service | `catalog.song.changed`、`playlist.changed` |
| 同步依赖 | catalog-service、playlist-service | 全量重建时通过内部 Feign 拉取数据 |

![search-service 架构与数据流图](./diagrams/07-search-service.png)

## 2. 模块结构

```
search-service
├── controller
│   ├── SearchController              关键词检索、搜索建议
│   └── AdminSearchController         重建索引、索引状态
├── service
│   ├── SearchService                 查询构造、结果组装、降级
│   ├── SongIndexService              歌曲文档写入/删除/重建
│   ├── PlaylistIndexService          歌单文档写入/删除/重建
│   └── ArtistIndexService            歌手文档写入/重建
├── mq
│   ├── SongIndexConsumer             消费 catalog.song.changed
│   └── PlaylistIndexConsumer         消费 playlist.changed
├── feign/CatalogClient / PlaylistClient
├── es/EsClientSupport                索引、别名、批量写入
└── config/ElasticsearchConfig
```

| 类 | 职责 |
|---|---|
| `SearchService` | 根据 `type` 选择索引/字段组合、构造 `multi_match`、高亮、分页 |
| `SongIndexService` | 按 `songId` 回查 catalog 内部接口，组装文档并 indexing |
| `PlaylistIndexService` | 按 `playlistId` 回查 playlist 内部接口，仅索引公开已发布歌单 |
| `ReindexService` | 拉全量数据 → 批量写入新版本索引 → 切换别名 → 删除旧索引 |

## 3. 接口设计

### 3.1 检索接口

`GET /api/search?keyword=民谣&type=ALL&page=1&size=10&sort=RELEVANCE`

| 参数 | 必填 | 说明 |
|---|---|---|
| keyword | 是 | 关键词，长度 1–50；为空返回 40001 |
| type | 否 | `ALL`（默认）/ `SONG` / `PLAYLIST` / `ARTIST` |
| page / size | 否 | 默认 1 / 10，size 最大 50 |
| sort | 否 | `RELEVANCE`（默认）/ `HOT`（仅歌单、歌曲按播放量） |

响应：

```json
{
  "code": 0,
  "data": {
    "page": 1, "size": 10, "total": 23, "tookMs": 18,
    "groups": {
      "songs": {
        "total": 8,
        "records": [{
          "id": 101, "title": "<em>民谣</em>里的夏天",
          "highlight": { "title": "<em>民谣</em>里的夏天", "artistNames": "KAIRO" },
          "artistNames": "KAIRO", "releaseYear": 2024, "durationSec": 68,
          "coverObjectKey": "covers/2026/12/xxx.jpg", "_score": 12.4
        }]
      },
      "playlists": { "total": 9, "records": [] },
      "artists": { "total": 6, "records": [] }
    }
  }
}
```

说明：

- 使用 `multi_match`：歌曲 `title^3`、`artistNames^2`、`albumTitle`、`tags`、`genre`；歌单 `title^3`、`description`、`creatorName`、`tags`。
- 高亮标签为 `<em>`，前端做白名单清洗或直接按纯文本渲染。
- `type=ALL` 时并发查询三个索引（或按需查询），结果按各自 `_score` 排序返回分组。
- Redis 可选缓存热点关键词结果（如 `cache:search:{type}:{md5(keyword)}:{page}:{size}`，TTL 60s），关键词变更类缓存不在本服务维护。

### 3.2 管理端接口（ADMIN）

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/admin/search/reindex?scope=ALL` | 触发全量重建（ALL / SONG / PLAYLIST / ARTIST） |
| GET | `/api/admin/search/status` | 返回各索引文档数、别名指向、集群健康度 |
| POST | `/api/admin/search/sync/{songId}` | 手动同步单曲索引（排障用） |

重建返回任务 ID（可同步执行小数据量；数据量大时异步）：

```json
{ "code": 0, "data": { "taskId": "reindex-20261222120000", "status": "RUNNING" } }
```

### 3.3 错误码

| 错误码 | 含义 |
|---|---|
| 40001 | 关键词为空或超出长度 |
| 40002 | type/sort 参数非法 |
| 40301 | 非 ADMIN 触发重建 |
| 50201 | Elasticsearch 不可用 |
| 50401 | 搜索超时 |

## 4. ES 索引设计

### 4.1 `song_v1`（别名 `song_read`）

| 字段 | 类型 | 说明 |
|---|---|---|
| id | long | 歌曲 ID |
| title | text（ik_max_word） | 权重 3；含 `fields` 精确子字段可选 |
| artistNames | text（ik_max_word） | 权重 2；同时存 keyword 子字段 |
| albumTitle | text（ik_smart） | 专辑名 |
| tags | keyword + text | 标签名 |
| genre | keyword | 主曲风 |
| releaseYear | integer | 发布时间（年代筛选可用） |
| durationSec | integer | 时长 |
| bpm | integer | 节拍 |
| playCount | long | 播放次数（由行为聚合回写可选） |
| status | keyword | 仅索引上架歌曲（`ON_SALE`） |
| coverObjectKey | keyword | 封面 key |
| updatedAt | date | 更新时间 |

### 4.2 `playlist_v1`（别名 `playlist_read`）

| 字段 | 类型 | 说明 |
|---|---|---|
| id | long | 歌单 ID |
| title | text（ik_max_word） | 权重 3 |
| description | text（ik_smart） | 描述 |
| creatorName | text | 创建者昵称 |
| tags | keyword + text | 分类标签 |
| visibility | keyword | 仅索引 `PUBLIC` |
| status | keyword | 仅索引 `PUBLISHED` |
| playCount | integer | 播放次数 |
| collectCount | integer | 收藏次数 |
| coverObjectKey | keyword | 封面 |
| updatedAt | date | 更新时间 |

### 4.3 `artist_v1`（别名 `artist_read`）

字段：`id`、`name`（text ik_max_word + keyword 子字段）、`avatarUrl`、`region`、`bio`。

> IK 分词插件版本必须与 ES 版本一致；索引 mapping 建在 `IndexInitializer`/脚本中，重建时创建 `song_v2`、`playlist_v2`、`artist_v2` 后切换别名，不直接删除正在服务的索引。

## 5. 核心流程

### 5.1 增量同步（事件驱动）

1. catalog-service 在歌曲/歌手/专辑变更后发布 `catalog.song.changed`；歌单变更后 playlist-service 发布 `playlist.changed`。
2. `SongIndexConsumer` 解析事件，查询 catalog-service 内部接口 `/internal/catalog/songs/{id}` 获取最新文档。
3. 若歌曲已下架/不存在：删除 ES 文档；否则按 `songId` 写入（index）文档。
4. `PlaylistIndexConsumer` 同理：仅当歌单 `visibility=PUBLIC` 且 `status=PUBLISHED` 时写入；否则删除文档。
5. 成功后手动 ack；失败重试后进入死信队列。消费幂等：ES 按 `_id` 索引为覆盖语义，天然幂等。

```java
@RabbitListener(queues = "search.song.queue")
public void onSongChanged(Message message, Channel channel,
                          @Header(AmqpHeaders.DELIVERY_TAG) long tag) throws IOException {
    try {
        SongChangedEvent evt = objectMapper.readValue(message.getBody(), SongChangedEvent.class);
        SongDoc doc = catalogClient.getSongInternal(evt.getData().getSongId());
        if (doc == null || doc.getStatus() != 1) {
            esClient.delete("song_v1", String.valueOf(evt.getData().getSongId()));
        } else {
            esClient.index("song_v1", String.valueOf(doc.getId()), songDocConverter.toMap(doc));
        }
        channel.basicAck(tag, false);
    } catch (Exception e) {
        log.error("song 索引同步失败", e);
        channel.basicNack(tag, false, true);
    }
}
```

### 5.2 全量重建（别名切换）

1. ADMIN 调用 `/api/admin/search/reindex?scope=SONG`。
2. 创建新版本索引 `song_v2`，写 mapping/settings。
3. 分页调用 catalog-service 内部导出接口拉取全量数据（每次 500 条），使用 BulkProcessor 批量写入。
4. 校验文档数量与业务数据量大致一致后，执行 aliases API：移除旧别名指向 `song_v1`，添加指向 `song_v2`。
5. 保留旧索引一段时间后删除；更新 `search_index_meta`（可选 Redis）或日志记录。
6. 歌单/歌手重建流程相同。

### 5.3 检索降级

- ES 集群异常/超时：捕获异常，返回明确错误（503/504）并记录指标；可选降级为只查 MySQL 的简单模糊查询（仅对歌曲标题/歌手名，通过内部 Feign）。
- ES 关闭（本地未启动）：服务仍可启动，但搜索接口返回 503；管理端 status 显示不可用。

## 6. 配置示例

```yaml
server:
  port: 8087
spring:
  application:
    name: search-service
  elasticsearch:
    uris: http://127.0.0.1:9200
    connection-timeout: 3s
    socket-timeout: 10s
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
  search:
    index-version: 1
    song-alias: song_read
    playlist-alias: playlist_read
    artist-alias: artist_read
```

## 7. 权限、安全与关键约束

- 检索接口公开只读；重建/状态/手动同步接口仅 ADMIN。
- 索引只包含公开可见内容：下架歌曲、私密/草稿/下架歌单绝不能进入索引。
- 索引写入只来自内部同步逻辑，不接受前端直接写 ES 文档。
- 关键词大小写统一由 ES 分词处理；限制最大长度，避免超大查询拖垮集群。
- 重建索引不能删除当前正在服务的索引；必须完整写入并切换别名后再清理旧索引。

## 8. 测试要点

| 场景 | 预期 |
|---|---|
| 搜索“民谣” | 返回歌曲/歌单/歌手分组结果，标题命中排在前面 |
| 搜索“KAIRO” | 命中歌手与歌曲（artistNames） |
| 空关键词 | 40001 |
| 分页与 type 过滤 | 结果按类型返回，分页正确 |
| 歌曲新增/更新事件 | 消费后 ES 文档更新，可被搜索到 |
| 歌曲下架事件 | ES 文档被删除，搜索不再出现 |
| 私密/草稿歌单事件 | 不入索引 |
| 全量重建 | 新索引文档数与数据量一致，别名切换后查询正常 |
| ES 关闭 | 搜索返回 503，服务不崩溃 |
| 非 ADMIN 调用重建接口 | 403 |

## 9. 启动与协作

- 依赖：Elasticsearch、RabbitMQ、catalog-service、playlist-service；无 MySQL 库。
- 本地建议仅搜索联调时启动 ES，堆内存 `-Xms256m -Xmx512m`，或通过 compose storage profile 启用。
- 启动后首次需执行一次全量重建或数据初始化同步；增量事件未覆盖历史数据。
- 本地启动参数：`-Xms96m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`。
