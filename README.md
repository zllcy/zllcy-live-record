# 直播录制

> 基于 Spring Boot 3 + JDK 21 的 B站 / 抖音直播监控与录制服务，前后端不分离，开箱即用。

## 功能

- 添加 B站、抖音直播间（支持完整链接、分享文案、短链接、房间号）
- 定时检测开播状态，开播后自动调用 ffmpeg 录制，无需转码（`-c copy`）
- 手动开始 / 停止录制；停止只结束本次录制，是否自动开录由列表中的「自动录制」开关控制
- 前端即时反馈：新增任务显示「启动中」并等待录制真正开始；检测 / 录制 / 停止 / 删除操作显示处理中状态，录制时长每秒刷新
- 任务启用 / 禁用、自动录制开关、清晰度设置、备注
- 页面设置：录制输出格式（跟随直播流 / MP4 / FLV / TS）、录制文件名模板、B站 / 抖音 Cookie
- 录制文件列表、筛选、在线预览、下载、单个 / 批量删除；FLV / TS 首次预览会自动转封装为 MP4
- 启动时自动把异常退出的录制标记为「已中断」，避免状态残留
- 任务与录制记录保存在单个 JSON 文件中，无需安装数据库
- 页面、接口与静态资源禁止浏览器缓存，前端更新后普通刷新即可获取最新版本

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
java -jar target/zllcy-live-record-1.0.0.jar
```

浏览器打开 <http://localhost:6868>。

开发时也可以直接：

```bash
mvn spring-boot:run
```

## 配置

所有配置都可以通过环境变量覆盖：

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `SERVER_PORT` | `6868` | HTTP 端口 |
| `DATA_FILE` | `./data/live-record.json` | 任务与录制记录的 JSON 文件 |
| `RECORD_DIR` | `./data/records` | 录制文件根目录 |
| `FFMPEG_PATH` | 本机 Windows 路径 | ffmpeg 可执行文件或安装目录 |
| `BILI_COOKIE` | 空 | B站登录 Cookie 的兜底配置，页面设置留空时使用 |
| `DOUYIN_COOKIE` | 空 | 抖音 Cookie 的兜底配置，页面设置留空时自动获取 `ttwid` |
| `MONITOR_SCAN_INTERVAL_MS` | `5000` | 任务扫描间隔 |
| `MONITOR_CHECK_INTERVAL_MS` | `30000` | 单个直播间最小检测间隔（代码下限 5 秒） |
| `MONITOR_START_COOLDOWN_MS` | `30000` | 自动开始录制冷却时间 |
| `MONITOR_OFFLINE_CONFIRM_COUNT` | `2` | 连续检测到未开播多少次后停止录制 |
| `MONITOR_MAX_PARALLEL_CHECKS` | `8` | 并发检测数量 |
| `RECORDING_STOP_GRACE_MS` | `8000` | 停止录制时等待 ffmpeg 正常退出的时间 |

### Cookie 与录制格式

点击右上角「设置」即可修改，保存后写入 `data/live-record.json`：

- 录制格式：默认「跟随直播流」，即 FLV 流保存为 `.flv`、HLS 流保存为 `.ts`；也可统一指定 MP4 / FLV / TS。使用 `-c copy` 封装，不重新编码，修改后仅对新录制生效。
- 录制文件名：模板默认 `{主播名称}-{日期}-{时间}`，例如 `英雄联盟赛事-20261204-174511.flv`。可用占位符：`{主播名称}`、`{日期}`（yyyyMMdd）、`{时间}`（HHmmss）、`{房间号}`、`{平台}`，扩展名会根据录制格式自动添加；留空恢复默认。
- B站 Cookie：浏览器登录后，从开发者工具复制完整 Cookie，至少包含 `SESSDATA`。匿名访问通常只能拿到「超清」及以下清晰度。
- 抖音 Cookie：默认自动访问首页获取 `ttwid`。如果提示风控 / 获取流地址失败，可填写完整浏览器 Cookie。

页面中的 Cookie 优先于环境变量；页面留空时回退到 `BILI_COOKIE` / `DOUYIN_COOKIE`。Cookie 属于敏感信息，配置文件方式建议使用环境变量。

## 使用说明

1. 点击「添加任务」，选择平台，粘贴直播间链接或输入房间号。
2. 默认开启「开播后自动录制」和「启用监控」，服务会按间隔检测直播状态。
3. 「录制」按钮可手动开始录制；「停止」只结束本次录制，不会改变「自动录制」开关。开启自动录制时，手动停止后若仍处于直播中，下一轮检测可能会自动开始新的录制；不想自动开录时请关闭列表里的开关。
4. 直播间下播（连续确认未开播）后，自动录制会自动停止并把任务恢复为等待状态。
5. 「录制文件」页面可以筛选、预览、下载、删除文件；勾选多个文件可批量删除，正在录制的文件不能删除或预览。
6. 预览 FLV / TS 文件时，服务会先用 ffmpeg 转封装为 MP4 并缓存，首次打开需要等待几秒钟；之后会直接复用缓存，可拖动进度条。

录制文件按 `录制目录/平台/主播名/` 保存，默认文件名：`主播名称-yyyyMMdd-HHmmss.flv`（默认跟随直播流，也可能是 `.ts`），或在设置中指定后使用 `.mp4` / `.flv` / `.ts`。文件名模板可在「设置」中修改，重复时会自动追加 `_2`、`_3`。

## HTTP API

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/tasks` | 任务列表 |
| POST | `/api/tasks` | 添加任务 |
| PUT | `/api/tasks/{id}` | 修改任务 |
| DELETE | `/api/tasks/{id}` | 删除任务 |
| POST | `/api/tasks/{id}/check` | 立即检测 |
| POST | `/api/tasks/{id}/record` | 手动开始录制 |
| POST | `/api/tasks/{id}/stop` | 停止当前录制（不改变自动录制开关） |
| GET | `/api/files?taskId=` | 录制文件列表 |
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

## 数据与目录

```
data/
├── live-record.json   # 任务、录制记录与页面设置（写入时先写临时文件再原子替换）
├── records/           # 录制文件
└── previews/          # FLV / TS 在线预览生成的 MP4 缓存
```

以上目录已在 `.gitignore` 中忽略。JSON 文件中时间字段为 UTC，页面展示时转换为浏览器本地时间。
备份时复制整个 `data/` 目录即可，任务配置与录制文件都在其中。

## 项目结构

```
src/main/java/com/zllcy/liverecord
├── config/       # 配置属性
├── domain/       # 实体与枚举
├── platform/     # B站 / 抖音接口客户端、链接解析
├── repository/   # JSON 文件存储
├── service/      # 监控、录制、任务、文件服务
└── web/          # 页面与 REST API
src/main/resources
├── templates/    # Thymeleaf 页面
└── static/       # CSS / JS
```

## 后续部署

Docker 部署暂未加入。容器化时注意：

- 基础镜像需安装 ffmpeg，并设置 `FFMPEG_PATH=/usr/bin/ffmpeg`
- 挂载 `/app/data`，保证 JSON 数据与录制文件持久化
- 时区按需设置 `TZ=Asia/Shanghai`
- 抖音接口有风控，建议配置 `DOUYIN_COOKIE`
