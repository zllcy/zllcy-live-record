<p align="center">
  <img src="docs/images/logo.png" width="88" alt="ZLLCY LIVE RECORD 应用图标">
</p>

<h1 align="center">ZLLCY LIVE RECORD</h1>

<p align="center">
  基于 Spring Boot 3 + JDK 21 的直播监控与录制服务<br>
  B站 / 抖音 / 斗鱼 / 虎牙 · 开播自动检测 · ffmpeg 无损录制 · 在线预览
</p>

<p align="center">
  <img alt="Java 21" src="https://img.shields.io/badge/Java-21-ED8B00?style=flat-square&logo=openjdk&logoColor=white">
  <img alt="Spring Boot 3.5.16" src="https://img.shields.io/badge/Spring%20Boot-3.5.16-6DB33F?style=flat-square&logo=springboot&logoColor=white">
  <img alt="Maven 3.6.3+" src="https://img.shields.io/badge/Maven-3.6.3%2B-C71A36?style=flat-square&logo=apachemaven&logoColor=white">
  <img alt="ffmpeg" src="https://img.shields.io/badge/ffmpeg-required-007808?style=flat-square&logo=ffmpeg&logoColor=white">
  <img alt="Docker" src="https://img.shields.io/badge/Docker-ready-2496ED?style=flat-square&logo=docker&logoColor=white">
</p>

前后端不分离的单体服务，内置 Thymeleaf 页面，开箱即用：添加直播间后按间隔检测开播状态，开播后自动调用 ffmpeg 录制（`-c copy`，无需转码），支持任务启停、清晰度与备注设置、按文件夹浏览录制文件、在线预览、下载与批量删除。既可以直接 `java -jar` 运行，也提供内置 ffmpeg 的 Docker 镜像，方便部署到 NAS。

## 界面预览

| 任务监控 | 添加任务 |
| :---: | :---: |
| <img src="docs/images/task-monitor.png" width="400" alt="ZLLCY LIVE RECORD 任务监控页面"> | <img src="docs/images/add-task.png" width="400" alt="ZLLCY LIVE RECORD 添加任务弹窗"> |

<p align="center"><sub>任务监控与添加任务界面，录制状态与时长实时刷新</sub></p>

## 功能

- 添加 B站、抖音、斗鱼、虎牙直播间（支持完整链接、分享文案、短链接、房间号）
- 定时检测开播状态，开播后自动调用 ffmpeg 录制，无需转码（`-c copy`）
- 手动开始 / 停止录制；停止会同时关闭该任务的自动录制，避免下一轮检测重新开录
- 前端即时反馈：新增任务显示「启动中」并等待录制真正开始；检测 / 录制 / 停止 / 删除操作显示处理中状态，录制时长每秒刷新
- 任务启用 / 禁用、自动录制开关、清晰度设置、备注
- 页面设置：录制输出格式（跟随直播流 / MP4 / FLV / TS）、录制文件名模板、B站 / 抖音 / 斗鱼 / 虎牙 Cookie；设置弹窗底部显示当前版本号
- 选择 MP4 时先按直播流原始封装（FLV / TS）录制，结束后再无损转封装为 MP4，避免异常退出产生无法播放的 MP4
- 录制文件列表、筛选、在线预览、下载、单个 / 批量删除；FLV / TS 首次预览会自动转封装为 MP4
- 录制文件不写入 JSON，直接递归扫描录制目录并按文件夹分组；手动移动、重命名或删除文件后刷新页面即可同步
- 启动时扫描 `.mp4.pending` 标记，继续把未完成的原始文件转换为 MP4，并清理转换中断留下的 `.mp4.part`
- 直播间任务与页面设置分别保存在两个 JSON 文件中，无需安装数据库
- 页面、接口与静态资源禁止浏览器缓存，前端更新后普通刷新即可获取最新版本
- 提供 Dockerfile 与 docker-compose，镜像内置 ffmpeg，数据目录可直接挂载持久化

## 环境要求

| 依赖 | 版本 | 说明 |
| --- | --- | --- |
| JDK | 21+ | 项目使用虚拟线程 |
| Maven | 3.6.3+ | |
| ffmpeg | 任意较新版本 | 需要能在 PATH 中找到，或通过 `FFMPEG_PATH` 指定 |

Windows 下若 ffmpeg 未加入 PATH，可在 `application.yml` 中修改 `app.ffmpeg-path`，或设置环境变量：

```bash
set FFMPEG_PATH=D:\Software\ffmpeg-7.0.2-full_build\bin\ffmpeg.exe
```

`FFMPEG_PATH` 既可以是可执行文件路径，也可以是安装目录（程序会自动拼接 `ffmpeg` / `ffmpeg.exe`）。

## 快速开始

```bash
# 构建
mvn -DskipTests package

# 运行
java -jar target/zllcy-live-record-1.1.0.jar
```

浏览器打开 <http://localhost:6868>。

开发时也可以直接：

```bash
mvn spring-boot:run
```

## Docker 部署

镜像内置 JDK 21 与 ffmpeg，运行时不依赖宿主机环境。部署相关文件都在 `deploy/` 目录：`Dockerfile`、`docker-compose.yml`（本地构建）、`docker-compose.nas.yml`（NAS）、`docker-entrypoint.sh`。

项目根目录的 `data/` 会挂载为容器的 `/app/data`，任务、设置、录制文件和预览缓存都在其中。

```bash
# 构建并启动（在项目根目录执行）
docker compose -f deploy/docker-compose.yml up -d --build

# 查看日志
docker compose -f deploy/docker-compose.yml logs -f

# 停止（数据保留在 ./data）
docker compose -f deploy/docker-compose.yml down
```

启动后访问 <http://localhost:6868>。

### 使用已发布镜像

镜像已发布到 Docker Hub：

- <https://hub.docker.com/r/zllcy/zllcy-live-record>
- `zllcy/zllcy-live-record:latest`（推荐，每次启动检查更新）
- `zllcy/zllcy-live-record:v1.1.0`（固定版本）

不需要源码或本地构建时，可参考 `deploy/docker-compose.nas.yml`。该 compose 使用 `latest` 标签并设置了 `pull_policy: always`，每次执行 `up -d` 都会重新拉取最新镜像。需要固定版本时，把镜像标签改回 `v1.1.0` 并删除 `pull_policy: always`。

当前发布镜像为 `linux/amd64` 架构；ARM 设备请参考下方 buildx 命令自行构建。

### NAS 部署

`deploy/docker-compose.nas.yml` 按 NAS 的 `/volume3/docker/...` 路径编写，可直接复制到 NAS 使用：

- `/volume3/docker/zllcy-live-record/data`：JSON 配置与预览缓存
- `/volume3/docker/zllcy-live-record/video`：录制文件
- 默认访问端口：`6868`

```bash
mkdir -p /volume3/docker/zllcy-live-record/{data,video}
docker compose -f deploy/docker-compose.nas.yml up -d
```

NAS compose 使用 `latest` 并设置 `pull_policy: always`，每次执行 `up -d` 都会拉取最新镜像。旧版 Docker Compose 不支持 `pull_policy` 时，使用：

```bash
docker compose pull
docker compose -f deploy/docker-compose.nas.yml up -d
```

如果宿主机端口被占用，修改 compose 中 `6868:6868` 左侧的端口。

容器启动时会自动修正 `data` 与录制目录的权限。如果页面仍提示「录制目录不可写」，可在 NAS 上手动把目录归属改为容器内应用用户（UID / GID 均为 `10001`），再重启容器：

```bash
sudo chown -R 10001:10001 /volume3/docker/zllcy-live-record/data /volume3/docker/zllcy-live-record/video
docker compose -f docker-compose.nas.yml up -d
```

启动日志出现 `[entrypoint] 警告: 无法修改录制目录权限` 时，通常表示挂载目录为只读，或 NAS 的 ACL 限制了容器执行 `chown`。

说明：

- 修改代码后重新执行 `docker compose -f deploy/docker-compose.yml up -d --build` 即可更新。
- 端口映射在 `deploy/docker-compose.yml` 中，默认 `6868:6868`；如果宿主机端口被占用，改冒号左侧即可。
- 国内网络无法拉取 Docker Hub 基础镜像时，在 `deploy/` 下创建 `.env` 并写入 `BASE_REGISTRY=docker.m.daocloud.io`。如需改回 Docker Hub，把该值改为 `docker.io` 或删除 `.env`。直接使用 `docker build` 时可传 `--build-arg BASE_REGISTRY=docker.m.daocloud.io`。
- B站 / 抖音 / 斗鱼 / 虎牙 Cookie 可以直接在页面「设置」中填写，保存在 `./data/settings.json`；也可以取消 compose 中 `BILI_COOKIE` / `DOUYIN_COOKIE` / `DOUYU_COOKIE` / `HUYA_COOKIE` 的注释后重启。
- 容器启动时会自动修正挂载目录权限并以非 root 用户运行应用。
- 服务本身没有登录鉴权，不建议直接暴露到公网；如需公网访问，请放在带访问控制的反向代理之后。
- 停止容器会向应用发送 SIGTERM，应用会先结束正在进行的 ffmpeg 录制，compose 中已预留 15 秒停止时间。

### 发布镜像

构建完成后可以推送到自己的镜像仓库，例如 Docker Hub：

```bash
docker build -f deploy/Dockerfile \
  --build-arg BASE_REGISTRY=docker.m.daocloud.io \
  -t <dockerhub用户名>/zllcy-live-record:v1.1.0 .
docker tag <dockerhub用户名>/zllcy-live-record:v1.1.0 <dockerhub用户名>/zllcy-live-record:latest
docker login
docker push <dockerhub用户名>/zllcy-live-record:v1.1.0
docker push <dockerhub用户名>/zllcy-live-record:latest
```

推送到 Docker Hub 的镜像本身与基础镜像来源无关，其他机器拉取运行不受影响。

需要同时支持 amd64 / arm64 时使用 buildx：

```bash
docker buildx build -f deploy/Dockerfile \
  --platform linux/amd64,linux/arm64 \
  --build-arg BASE_REGISTRY=docker.m.daocloud.io \
  -t <dockerhub用户名>/zllcy-live-record:v1.1.0 --push .
```

## 配置

所有配置都可以通过环境变量覆盖：

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `SERVER_PORT` | `6868` | HTTP 端口 |
| `DATA_DIR` | `./data` | 数据目录，包含 `tasks.json`、`settings.json` 与预览缓存 |
| `RECORD_DIR` | `./data/records` | 录制文件根目录 |
| `FFMPEG_PATH` | 本机 Windows 路径 | ffmpeg 可执行文件或安装目录 |
| `BILI_COOKIE` | 空 | B站登录 Cookie 的兜底配置，页面设置留空时使用 |
| `DOUYIN_COOKIE` | 空 | 抖音 Cookie 的兜底配置，页面设置留空时自动获取 `ttwid` |
| `DOUYU_COOKIE` | 空 | 斗鱼 Cookie 的兜底配置，页面设置留空时使用；原画被降档时可填写登录 Cookie |
| `HUYA_COOKIE` | 空 | 虎牙 Cookie 的兜底配置，页面设置留空时使用；虎牙通常不需要 Cookie |
| `MONITOR_SCAN_INTERVAL_MS` | `5000` | 任务扫描间隔 |
| `MONITOR_CHECK_INTERVAL_MS` | `30000` | 单个直播间最小检测间隔（代码下限 5 秒） |
| `MONITOR_START_COOLDOWN_MS` | `30000` | 自动开始录制冷却时间 |
| `MONITOR_OFFLINE_CONFIRM_COUNT` | `2` | 连续检测到未开播多少次后停止录制 |
| `MONITOR_MAX_PARALLEL_CHECKS` | `8` | 并发检测数量 |
| `RECORDING_STOP_GRACE_MS` | `8000` | 停止录制时等待 ffmpeg 正常退出的时间 |

### Cookie 与录制格式

点击右上角「设置」即可修改，保存后写入 `data/settings.json`：

- 录制格式：默认「跟随直播流」，即 FLV 流保存为 `.flv`、HLS 流保存为 `.ts`；也可统一指定 MP4 / FLV / TS。所有格式都使用 `-c copy`，不重新编码，修改后仅对新录制生效。
- 选择 MP4 时，录制过程仍然写入直播流原始封装的临时文件（`.flv` / `.ts`），同时创建一个零字节的 `<文件名>.mp4.pending` 标记，录制列表显示的就是磁盘上实际写入的文件；结束后显示「转换中」，由 ffmpeg 无损转封装并生成带 `faststart` 的 MP4，成功后删除原始文件和标记。这样即使录制或应用被强制终止，原始 FLV / TS 也能正常播放，应用下次启动会根据标记继续完成转换；转换失败时会保留原始文件并删除标记。
- 录制文件名：模板默认 `{主播名称}-{日期}-{时间}`，例如 `英雄联盟赛事-20261204-174511.flv`。可用占位符：`{主播名称}`、`{日期}`（yyyyMMdd）、`{时间}`（HHmmss）、`{房间号}`、`{平台}`，扩展名会根据录制格式自动添加；留空恢复默认。
- B站 Cookie：浏览器登录后，从开发者工具复制完整 Cookie，至少包含 `SESSDATA`。匿名访问通常只能拿到「超清」及以下清晰度。
- 抖音 Cookie：默认自动访问首页获取 `ttwid`。如果提示风控 / 获取流地址失败，可填写完整浏览器 Cookie。
- 斗鱼 Cookie：匿名请求一般能取到流；如果原画被降档或提示加密参数失败，可填写浏览器 Cookie（包含 `dy_did` 时优先使用其中的设备 ID）。
- 虎牙 Cookie：Web 播放器接口通常无需登录；遇到风控或取流失败时再填写浏览器 Cookie。

页面中的 Cookie 优先于环境变量；页面留空时回退到 `BILI_COOKIE` / `DOUYIN_COOKIE` / `DOUYU_COOKIE` / `HUYA_COOKIE`。Cookie 属于敏感信息，配置文件方式建议使用环境变量。

## 使用说明

1. 点击「添加任务」，选择平台，粘贴直播间链接或输入房间号。
2. 默认开启「开播后自动录制」和「启用监控」，服务会按间隔检测直播状态。
3. 「录制」按钮可手动开始录制；「停止」会结束本次录制并关闭「自动录制」开关，避免下一轮检测重新开录。如需继续自动录制，请重新打开开关。
4. 直播间下播（连续确认未开播）后，自动录制会自动停止并把任务恢复为等待状态。
5. 「录制文件」页面可以筛选、预览、下载、删除文件；勾选多个文件可批量删除，录制中或转换中的文件不能删除、预览或下载。
6. 预览 FLV / TS 文件时，服务会先用 ffmpeg 转封装为 MP4 并缓存，首次打开需要等待几秒钟；之后会直接复用缓存，可拖动进度条。

录制文件按 `录制目录/平台/主播名/` 保存，默认文件名：`主播名称-yyyyMMdd-HHmmss.flv`（默认跟随直播流，也可能是 `.ts`），或在设置中指定后使用 `.mp4` / `.flv` / `.ts`。文件名模板可在「设置」中修改，重复时会自动追加 `_2`、`_3`。

录制文件页面直接递归扫描录制目录，按实际文件夹分组，不依赖 JSON 索引；手动移动、重命名或删除文件后刷新即可同步。文件状态只区分「录制中 / 转换中 / 已完成」，开始时间优先从文件名中的 `yyyyMMdd-HHmmss` 推断，无法推断时使用文件创建时间，时长按文件结束时间估算。指定 MP4 时，结束到转换完成之间状态为「转换中」，此时不能预览、下载或删除。

## HTTP API

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/tasks` | 任务列表 |
| POST | `/api/tasks` | 添加任务 |
| PUT | `/api/tasks/{id}` | 修改任务 |
| DELETE | `/api/tasks/{id}` | 删除任务 |
| POST | `/api/tasks/{id}/check` | 立即检测 |
| POST | `/api/tasks/{id}/record` | 手动开始录制 |
| POST | `/api/tasks/{id}/stop` | 停止当前录制并关闭自动录制 |
| GET | `/api/files` | 扫描录制目录并返回文件列表 |
| DELETE | `/api/files/{id}` | 删除录制文件 |
| POST | `/api/files/batch-delete` | 批量删除录制文件 |
| GET | `/api/files/{id}/download` | 下载录制文件 |
| POST | `/api/files/{id}/preview` | 准备预览（FLV / TS 会转封装为 MP4） |
| GET | `/api/files/{id}/preview/content` | 播放预览（支持 Range） |
| GET | `/api/system` | ffmpeg、录制目录、磁盘、任务统计 |
| GET | `/api/settings` | 读取页面设置 |
| PUT | `/api/settings` | 保存录制格式、文件名模板与 Cookie |

添加任务示例：

```bash
curl -X POST http://localhost:6868/api/tasks \
  -H "Content-Type: application/json" \
  -d '{"platform":"BILIBILI","room":"6","quality":"10000"}'
```

`POST /api/tasks` 会同步完成首次状态检测；如果任务开启了自动录制且直播间正在直播，接口会等 ffmpeg 真正启动后才返回，响应中的 `recording` 即为进行中的录制。

文件接口中的 `{id}` 是文件相对路径的 URL-safe Base64 编码，移动或重命名文件后 `id` 会变化；页面每次刷新都会重新获取，不需要维护额外状态。

## 数据与目录

```
data/
├── tasks.json         # 直播间任务（写入时先写临时文件再原子替换）
├── settings.json      # 页面设置：录制格式、文件名模板、Cookie
├── records/           # 录制文件，按平台 / 主播等实际文件夹分级
└── previews/          # FLV / TS 在线预览生成的 MP4 缓存
```

以上目录已在 `.gitignore` 中忽略。录制文件以磁盘为准，手动移动或删除后页面刷新即可同步，但也因此无法再展示录制时的房间号、直播标题等信息。MP4 转换期间录制目录会短暂出现 `.mp4.pending` 标记和 `.mp4.part` 临时文件，应用启动时会自动继续转换并清理这些临时文件。

`tasks.json` 的结构为 `{"taskSequence": 2, "tasks": [...]}`；`settings.json` 的内容就是设置对象本身，不再包裹其他字段。JSON 文件中时间字段为 UTC，页面展示时转换为浏览器本地时间。

备份时复制整个 `data/` 目录即可，任务配置与录制文件都在其中。

## 项目结构

```
src/main/java/com/zllcy/liverecord
├── config/       # 配置属性
├── domain/       # 实体与枚举
├── platform/     # B站 / 抖音 / 斗鱼 / 虎牙接口客户端、链接解析
├── repository/   # JSON 文件存储
├── service/      # 监控、录制、任务、文件服务
└── web/          # 页面与 REST API
src/main/resources
├── templates/    # Thymeleaf 页面
└── static/       # CSS / JS
deploy/
├── Dockerfile
├── docker-compose.yml       # 本地源码构建
├── docker-compose.nas.yml   # NAS 部署（使用已发布镜像）
└── docker-entrypoint.sh
```

## 容器化说明

- 运行镜像基于 `eclipse-temurin:21-jre-noble`（Ubuntu 24.04 LTS），通过 apt 安装 ffmpeg，`FFMPEG_PATH` 默认为 `/usr/bin/ffmpeg`。
- 构建阶段使用 Maven 官方镜像，首次构建需要下载依赖，之后可复用 Docker 层缓存。
- `/app/data` 通过 volume 持久化；备份时复制宿主机对应的 `data/` 目录即可。
- 时区默认 `Asia/Shanghai`，可在 compose 中修改 `TZ`。
- 抖音接口有风控，建议配置 `DOUYIN_COOKIE`。
