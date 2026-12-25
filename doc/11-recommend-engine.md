# recommend-engine 实现方案与设计文档

> 端口：8090 ｜ 数据库：无（无状态纯计算）｜ 技术：Python 3.11+、FastAPI、Uvicorn、Pydantic、numpy、pandas、scikit-learn
> 定位：推荐算法引擎，负责画像计算、协同/内容召回、融合排序、雷达重合惩罚、理由生成与离线评估

## 1. 服务定位与边界

**负责**

- 提供 `/engine/profile`：根据有效播放事件与歌曲元数据计算用户曲风/歌手/年代权重
- 提供 `/engine/recommend`：协同过滤 + 内容推荐、归一化融合、雷达重合惩罚、推荐理由
- 提供 `/engine/evaluate`：离线数据集对比实验（Recall@10、NDCG@10 等）
- 与 Java recommend-service 的 HTTP 契约实现；内部 Token 校验
- 离线评估脚本与在线引擎共享算法代码

**不负责**

- 不连接 MySQL、Redis、RabbitMQ、Nacos（不做服务注册；由 Java 侧配置 base-url）
- 不暴露到 Gateway，不接受浏览器直连
- 不保存业务数据，不做权限/用户身份判定（由 Java 侧传入 `userId` 与数据）

**调用关系**

| 方向 | 对象 | 说明 |
|---|---|---|
| 上游（唯一） | recommend-service | 内部 HTTP 调用 `/engine/*`，带 `X-Internal-Token` |
| 依赖库 | numpy / pandas / scikit-learn | 向量计算、离线评估 |
| 离线 | scripts/evaluate.py | 读取离线数据集，输出对比指标 |

![recommend-engine 架构与数据流图](./diagrams/11-recommend-engine.png)

## 2. 目录结构

```
recommend-engine/
├── app/
│   ├── main.py              FastAPI 实例、路由、内部 Token 中间件
│   ├── schemas.py           Pydantic 请求/响应模型
│   ├── profile.py           画像计算（权重、时间衰减、Top 特征）
│   ├── recall.py            协同用户相似度、内容相似度
│   ├── rank.py              归一化、α 融合、雷达贪心与 Jaccard 惩罚
│   ├── reason.py            推荐理由生成
│   ├── config.py            默认参数（可由请求 params 覆盖）
│   └── utils.py             数值归一化、向量工具
├── scripts/
│   └── evaluate.py          离线评估（时间切分、Recall@10、NDCG@10）
├── tests/
│   ├── test_profile.py
│   ├── test_recall_rank.py
│   └── test_api.py
├── data/                    离线评估样例数据（CSV/JSON，仅本地）
├── requirements.txt
└── README.md
```

## 3. 接口契约

所有接口前缀 `/engine`，请求头 `X-Internal-Token` 必须与 Java 配置一致，否则返回 403。请求与响应均为 JSON，时间字段 ISO-8601 带时区。

### 3.1 `GET /health`

```json
{ "status": "UP", "service": "recommend-engine", "version": "1.0.0" }
```

### 3.2 `POST /engine/profile`

**请求**

```json
{
  "userId": 1001,
  "now": "2026-12-22T00:05:00+08:00",
  "events": [
    {
      "eventNo": "e1", "songId": 101, "playlistId": 21, "source": "USER",
      "playedSec": 42, "durationSec": 68, "startedAt": "2026-12-20T10:00:00+08:00"
    }
  ],
  "songs": [
    { "songId": 101, "genres": ["民谣"], "artistIds": [1], "releaseYear": 2024 }
  ],
  "favoriteSongIds": [205],
  "params": { "decayDays": 30, "favoriteWeight": 3.0, "maxDailyPerSong": 3, "topK": 10 }
}
```

**响应**

```json
{
  "genres": { "3": 0.45, "7": 0.22 },
  "artists": { "1": 0.32, "5": 0.11 },
  "eras": { "2020s": 0.55, "2010s": 0.20 },
  "topFeatures": [
    { "kind": "GENRE", "id": "3", "name": "民谣", "weight": 0.45, "ratio": 0.67 }
  ],
  "eventCount": 18,
  "updatedAt": "2026-12-22T00:05:00+08:00"
}
```

> 标签展示名可由 Java 侧二次映射（引擎只关心 ID 与权重；若传入 name 字段则原样带回）。

### 3.3 `POST /engine/recommend`

**请求**

```json
{
  "userId": 1001,
  "mode": "DAILY",
  "profile": {
    "genres": { "3": 0.45 }, "artists": { "1": 0.32 }, "eras": { "2020s": 0.55 },
    "topFeatures": [{ "kind": "GENRE", "id": "3", "name": "民谣", "weight": 0.45 }]
  },
  "candidates": [
    {
      "playlistId": 21,
      "songIds": [8, 2, 9, 4],
      "features": {
        "songs": [
          { "songId": 8, "genres": ["民谣"], "artistIds": [1], "releaseYear": 2024, "durationSec": 68, "audioStatus": "NORMAL" },
          { "songId": 2, "genres": ["流行"], "artistIds": [2], "releaseYear": 2021, "durationSec": 70, "audioStatus": "NORMAL" }
        ]
      }
    }
  ],
  "recentSongIds": [101, 205],
  "coInteractions": [],
  "params": {
    "alpha": 0.6, "beta1": 0.2, "beta2": 0.1, "topN": 10,
    "recentDecayDays": 7
  }
}
```

**响应**

```json
{
  "mode": "DAILY",
  "alpha": 0.6,
  "items": [
    {
      "playlistId": 21, "rank": 1,
      "scoreC": 0.82, "scoreT": 0.74, "baseScore": 0.788,
      "overlapPenalty": 0.0, "finalScore": 0.788,
      "reason": { "type": "CONTENT", "feature": "民谣", "text": "最近常听民谣" }
    }
  ],
  "usedSignals": { "collaborative": true, "content": true }
}
```

- 若某一路（如协同）无有效信号：`scoreC` 为 `null`，基础分只使用内容分（等同于单路归一化/置 0），`usedSignals.collaborative=false`。
- `mode`：`DAILY` 或 `RADAR`（`HOME` 可由 Java 侧用 `DAILY` 或热门兜底复用）。

### 3.4 `POST /engine/evaluate`

**请求**

```json
{
  "datasetPath": "data/eval_2026.json",
  "alpha": [0.0, 0.2, 0.4, 0.6, 0.8, 1.0],
  "topN": 10,
  "methods": ["POPULAR", "CF", "CONTENT", "HYBRID", "HYBRID_RADAR"]
}
```

**响应**

```json
{
  "results": [
    { "method": "POPULAR", "recallAt10": 0.214, "ndcgAt10": 0.121, "avgOverlap": 0.42, "avgArtistCount": 3.8 },
    { "method": "CF", "recallAt10": 0.310, "ndcgAt10": 0.198, "avgOverlap": 0.36, "avgArtistCount": 4.1 },
    { "method": "CONTENT", "recallAt10": 0.298, "ndcgAt10": 0.186, "avgOverlap": 0.33, "avgArtistCount": 4.3 },
    { "method": "HYBRID", "recallAt10": 0.352, "ndcgAt10": 0.231, "avgOverlap": 0.34, "avgArtistCount": 4.4 },
    { "method": "HYBRID_RADAR", "recallAt10": 0.341, "ndcgAt10": 0.224, "avgOverlap": 0.24, "avgArtistCount": 5.0 }
  ]
}
```

离线评估可仅通过命令行脚本执行，接口用于集成演示/报告数据生成；`datasetPath` 限制在 `data/` 目录内（防路径穿越）。

### 3.5 错误响应

| HTTP / 错误码 | 含义 |
|---|---|
| 401 / 40101 | 缺少或错误的 `X-Internal-Token` |
| 422 / 40001 | Pydantic 参数校验失败 |
| 404 / 40401 | 数据集文件不存在（evaluate） |
| 500 / 50001 | 未捕获算法异常（记录日志，返回 requestId） |

## 4. 算法实现方案

### 4.1 画像计算（`profile.py`）

**输入数据约束**：Java 侧只传未排除且非 FRIEND 的有效事件；`playedSec=0` 的事件可过滤。`songs` 提供 `genres`（标签名或 ID）、`artistIds`、`releaseYear`。

**事件权重**

1. 播放比例：`ratio = min(playedSec, durationSec) / max(durationSec, 1)`；有效比例建议 `≥ 0.2` 才参与（短暂试听权重低）。
2. 播放权重：`playWeight = ratio`（完整播放更高）；`ratio >= 0.9` 可加完整播放系数（默认 1.2，可配）。
3. 收藏权重：`favoriteWeight`（默认 3.0，验证集选择），按收藏歌曲累加到对应特征；无 `favoriteSongIds` 时由 Java 以事件形式传入或忽略。
4. 单日重复上限：同一用户同一天同一歌曲的重复播放贡献设上限 `maxDailyPerSong`（默认 3 次或等效权重上限），避免循环播放主导画像。
5. 时间衰减：`decay = exp(-daysSinceStarted / decayDays)`，`decayDays` 默认 30；若事件超过 `eventWindowDays`（Java 侧已过滤）。
6. 最终事件贡献：`w = playWeight * decay`（收藏 → `favoriteWeight` 加权汇总）。

**特征聚合**

- 对歌曲的每个曲风标签，累加 `w` 得到曲风权重；歌手（可能多歌手）按均分或主歌手加权（默认均分）；发行年代按 `decade`（如 `2020s`）累加。
- 归一化：各维度权重除以该维度总和，得到 0–1 的比例分布（用于展示与余弦相似度）；另保留未归一化原始权重用于评分。
- `topFeatures`：按权重排序取 Top K（默认 10），包含 `kind`、`id`、`name`（若有）、`weight`、`ratio`。

```python
def build_profile(req: ProfileRequest) -> ProfileResponse:
    song_map = {s.song_id: s for s in req.songs}
    daily_usage: dict[tuple[int, int, date], float] = {}
    genre, artist, era = Counter(), Counter(), Counter()
    for e in req.events:
        s = song_map.get(e.song_id)
        if not s:
            continue
        ratio = min(e.played_sec, e.duration_sec) / max(e.duration_sec, 1)
        if ratio < 0.2:
            continue
        days = max((req.now - e.started_at).total_seconds() / 86400, 0)
        decay = math.exp(-days / req.params.decay_days)
        w = min(ratio, 1.0) * decay
        if ratio >= 0.9:
            w *= 1.2
        # 单日同歌上限
        key = (req.user_id, e.song_id, e.started_at.date())
        used = daily_usage.get(key, 0.0)
        allowed = max(req.params.max_daily_per_song - 1, 0) * 1.0  # 以次数近似上限
        if used >= allowed and used > 0:
            continue
        daily_usage[key] = used + 1

        for g in s.genres:
            genre[str(g)] += w
        if s.artist_ids:
            share = w / len(s.artist_ids)
            for a in s.artist_ids:
                artist[str(a)] += share
        if s.release_year:
            era[f"{s.release_year // 10 * 10}s"] += w

    # favoriteSongIds 另加 favorite_weight * 1.0 到对应特征（按歌曲标签）
    for sid in req.favorite_song_ids:
        s = song_map.get(sid)
        if not s:
            continue
        w = req.params.favorite_weight
        for g in s.genres:
            genre[str(g)] += w
        if s.artist_ids:
            for a in s.artist_ids:
                artist[str(a)] += w / len(s.artist_ids)
        if s.release_year:
            era[f"{s.release_year // 10 * 10}s"] += w

    return ProfileResponse(
        genres=normalize(genre), artists=normalize(artist), eras=normalize(era),
        top_features=top_features(genre, artist, era, req.params.top_k),
        event_count=len(req.events), updated_at=req.now,
    )
```

> 上述为骨架，若 Java 侧按“单日同歌贡献上限”已处理或需精确权重上限，可按事件组聚合为同一天同一歌曲的总贡献再截断。

### 4.2 内容打分（`recall.py`）

- 歌单内容特征：将歌单曲目聚合为向量：曲风向量（各歌曲曲风权重求和并归一化）、歌手向量、年代向量；亦可按歌曲权重均分或按曲目热度加权（默认均分）。
- 用户画像向量来自画像输出（归一化分布）。
- 内容相似度：三维度余弦相似度的加权和（默认曲风 0.5、歌手 0.3、年代 0.2，可配并写入响应/日志）：
  `T = 0.5 * cos(genre_u, genre_p) + 0.3 * cos(artist_u, artist_p) + 0.2 * cos(era_u, era_p)`。
- 无画像或画像为空：`T=null`。

### 4.3 协同过滤打分（`recall.py`）

- 输入：`coInteractions`（Java 侧从 behavior 事件聚合的用户-歌单交互矩阵片段，或离线提供的邻居交互数据）与当前用户交互集合；若 Java 未提供邻居数据，则协同路无信号（`C=null`）。
- 用户余弦相似度：对用户-歌单交互向量（权重可由播放时长归一化·时间衰减得到）计算 `sim(u,v) = dot(u,v) / (||u||·||v||)`。
- 选取相似度最高且大于阈值（默认 0.1）、有共同交互的 K 个邻居（默认 20）。
- 邻居歌单得分加权平均：`C(p) = Σ sim(u,v) * score(v,p) / Σ sim(u,v)`；未交互的歌单不参与该用户得分。
- 归一化：对候选分数 min-max 归一化到 0–1（若全相同则置 0.5 或 0，按实现约定；全无信号为 null）。

### 4.4 融合与排序（`rank.py`）

- 归一化 C 与 T 到 `[0,1]`；若两路均有信号：
  `base = alpha * C + (1 - alpha) * T`，`alpha ∈ [0,1]`（由 Java 参数/验证集确定）。
- 某一路无信号：只用另一路（不做 0.5 折中），保证新用户/新歌单可推荐。
- 对 `base` 降序排序，取 Top N（默认 10）。`DAILY` 模式按 `base` 排序。
- 若候选为空：返回空 `items`，Java 侧走热门兜底。

### 4.5 雷达音乐（`RADAR` 模式）

- `recentSet`：`recentSongIds` 去重集合（Java 已按近 N 天与排除规则准备）。
- `selectedUnion`：本批已选歌单曲目并集（初始为空）。
- 候选歌单的 `songSet` 为去重后的 `songIds` 集合（剔除 `audioStatus != NORMAL` 的歌曲可选，Java 侧也可提前过滤）。
- Jaccard 重合度：`J(A,B) = |A∩B| / max(|A∪B|, 1)`（两者都空时为 0）。
- 重合惩罚：`penalty = beta1 * J(songSet, recentSet) + beta2 * J(songSet, selectedUnion)`。
- `final = base - penalty`；贪心循环：
  1. 计算所有剩余候选的 `penalty` 与 `final`；
  2. 选 `final` 最大者（相同分按 `base` 降序）；
  3. 加入结果，`selectedUnion |= songSet`；
  4. 重复至选满 `topN` 或候选用尽。
- 保留每张歌单的 `overlapPenalty`、`finalScore` 供落库展示；`rank` 按选择顺序。
- 示例（总方案）：候选甲 10 首中 8 首与已选 10 首重合 → `J = 8/12`；候选乙仅 2 首重合 → `J = 2/18`；`base` 相同时乙优先。

### 4.6 推荐理由（`reason.py`）

按优先级生成 `reason`：

1. **协同信号占主导**（`scoreC` 贡献 > 阈值或内容无信号且有协同）：`{"type":"CF","text":"口味相似的听众也常听"}`。
2. **内容信号占主导**：取用户画像中与候选歌单特征匹配贡献最高的特征（曲风优先于歌手、年代），例如 `{"type":"CONTENT","feature":"民谣","text":"最近常听民谣"}`；歌手可生成 `{"type":"CONTENT","feature":"KAIRO","kind":"ARTIST","text":"最近常听 KAIRO"}`。
3. **热门兜底**（Java 侧未经过引擎时）：`{"type":"HOT","text":"热门精选"}`。
4. 理由中不出现其他用户 ID、昵称或听歌记录。

### 4.7 离线评估（`scripts/evaluate.py`）

**数据集切分**

- 按时间先后划分训练 / 验证 / 测试区间（例如 70% / 15% / 15% 时间点切分）；画像、热度、曲库快照只使用预测时点已知信息。
- 测试期首次主动收藏的可推荐歌单作为正例；记录没有正例的用户数。

**对比方法**

| 方法 | 说明 |
|---|---|
| `POPULAR` | 按播放量/收藏量热门排序 |
| `CF` | 仅协同过滤 C |
| `CONTENT` | 仅内容推荐 T |
| `HYBRID` | α 融合 C 与 T（α 在验证集选择） |
| `HYBRID_RADAR` | 在 HYBRID 基础上加入重合惩罚（β1/β2 验证集选择） |

**指标**

- `Recall@10 = |Top10 ∩ 正例| / |正例|`（按用户平均）
- `NDCG@10 = DCG@10 / IDCG@10`，`DCG@10 = Σ_{i=1..10} rel_i / log2(i+1)`（rel_i 为 1 表示命中正例）
- 平均曲目重合度（推荐列表内歌单两两 Jaccard 均值）、平均歌手数
- 调参：在验证集上网格搜索 `alpha`、`decayDays`、`favoriteWeight`、`maxDailyPerSong`、`beta1/beta2`，输出最优参数与测试集结果；报告中如实保留未达预期的对照结果。

**运行方式**

```bash
cd recommend-engine
python -m venv .venv && .venv\Scripts\activate       # Windows
pip install -r requirements.txt
uvicorn app.main:app --host 127.0.0.1 --port 8090
python scripts/evaluate.py --dataset data/eval.json --out data/eval_result.json
pytest -q
```

## 5. 依赖与配置

`requirements.txt`（版本在实际搭建时锁定）：

```
fastapi
uvicorn[standard]
pydantic>=2
numpy
pandas
scikit-learn
httpx
pytest
```

环境变量/配置（`app/config.py`）：

| 变量 | 默认 | 说明 |
|---|---|---|
| `ENGINE_INTERNAL_TOKEN` | 与 Java `music.internal-token` 一致 | 校验 `X-Internal-Token` |
| `ENGINE_PORT` | 8090 | 监听端口 |
| `ENGINE_EVAL_DATA_DIR` | `./data` | evaluate 允许读取的数据目录 |
| `ENGINE_MAX_EVENTS` | 20000 | 单请求事件数上限（防过大请求） |
| `ENGINE_MAX_CANDIDATES` | 2000 | 候选歌单上限 |
| `ENGINE_LOG_LEVEL` | INFO | 日志级别 |

## 6. 安全、性能与关键约束

- 服务只绑定 `127.0.0.1` 或内网地址，不对公网开放；不配置网关路由。
- 所有请求经中间件校验 `X-Internal-Token`；校验失败直接 401。
- 无数据库连接、无 MQ 消费、无用户会话；不保存请求中的用户行为数据（仅日志可打脱敏摘要：userId、事件数、候选数、耗时）。
- 向量计算使用 numpy 向量化；候选 2000 以内时单次推荐应 < 500ms（目标 P95 < 1s）。
- Pydantic 严格校验字段类型与范围（`alpha` 0–1，`beta` 非负，`playedSec >= 0`，时长 > 0 等）。
- 算法变更时同步更新 Java 的契约测试样例（JSON 例）。
- 离线评估与在线引擎共用 `app/profile.py`、`app/recall.py`、`app/rank.py` 中的函数，避免两套逻辑结果不一致。

## 7. 测试要点

| 测试 | 预期 |
|---|---|
| `/health` 无 Token | 可访问或按约定校验（建议无需 Token） |
| `/engine/profile` 无 `X-Internal-Token` 或错误 Token | 401 |
| 空事件列表调用 profile | 返回空画像或全 0 权重，不报 500 |
| 单事件播放比例 0.5 + 时间衰减 | 权重为正且随时间减少（固定 now 断言） |
| 单日同歌重复超上限 | 超过部分不计入画像 |
| 收藏歌曲加权 | 对应曲风/歌手权重显著增加 |
| 单路缺失（无协同数据） | `usedSignals.collaborative=false`，按内容分排序 |
| α=0 / α=1 | 退化为纯内容 / 纯协同 |
| 雷达模式重合惩罚 | 高重合候选 `overlapPenalty` 更大、排名下降 |
| 理由生成 | 内容主导返回 CONTENT 理由；无理由时不泄露用户信息 |
| 离线评估脚本 | 生成 Recall@10、NDCG@10 等结果文件，不同方法有对比 |
| 非法参数（alpha=2、负时长） | 422 校验失败 |

## 8. 启动与协作

- 启动：`uvicorn app.main:app --host 127.0.0.1 --port 8090`（或 `python -m app`）。
- 由 recommend-service 通过 Nacos 配置的 `music.engine.base-url` 调用；不需要注册 Nacos。
- 本地开发可先启动引擎，再用 curl/HTTP 文件验证契约；随后启动 recommend-service 联调。
- 内存占用约 100–250MB，CPU 轻量；在 16G 本机可与其他服务并行运行。
