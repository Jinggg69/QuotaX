<h1 align="center">QuotaX</h1>

<p align="center">面向 API 应用的额度管理与流水审计系统</p>

<p align="center">
  <img alt="Java 21" src="https://img.shields.io/badge/Java-21-E76F00?style=flat-square&amp;logo=openjdk&amp;logoColor=white">
  <img alt="Spring Boot 3.5" src="https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F?style=flat-square&amp;logo=springboot&amp;logoColor=white">
  <img alt="MySQL 8.4" src="https://img.shields.io/badge/MySQL-8.4-4479A1?style=flat-square&amp;logo=mysql&amp;logoColor=white">
  <img alt="Vue 3.5" src="https://img.shields.io/badge/Vue-3.5-42B883?style=flat-square&amp;logo=vuedotjs&amp;logoColor=white">
  <img alt="TypeScript 5.9" src="https://img.shields.io/badge/TypeScript-5.9-3178C6?style=flat-square&amp;logo=typescript&amp;logoColor=white">
  <img alt="Vite 8" src="https://img.shields.io/badge/Vite-8-646CFF?style=flat-square&amp;logo=vite&amp;logoColor=white">
</p>

<p align="center">
  <a href="#项目概述">项目概述</a> ·
  <a href="#功能介绍">功能介绍</a> ·
  <a href="#技术亮点">技术亮点</a> ·
  <a href="#技术栈">技术栈</a> ·
  <a href="#本地开发">本地开发</a>
</p>

## 项目概述

QuotaX 是面向内部 AI API 的额度管理、用量计费与对账平台。团队可以把摘要等 AI 能力开放给客服、会议纪要等业务系统，为每个应用分配独立的 API Key，并用共享额度账户统一控制 API 消费。

从一次请求进入系统，到额度预占、计量结算，再到日账单和差异复核，QuotaX 用请求号串联调用、回执和额度流水。调用方可以查询自己的请求状态和扣费结果，运营人员可以掌握整体消耗，也可以从账单追溯到单笔调用，核对费用是怎么产生的。

| 目录                     | 用途                                   |
| ------------------------ | -------------------------------------- |
| `backend/quotax-common/` | 接口路径、错误码和业务规则常量         |
| `backend/quotax-pojo/`   | 请求 DTO、数据库实体和响应 VO          |
| `backend/quotax-server/` | Spring Boot 应用、业务模块和数据库迁移 |
| `frontend/`              | 运营管理台                             |
| `scripts/`               | 构建检查与接口冒烟验证脚本             |

## 功能介绍

### 运营工作台

登录后默认进入工作台（`/`）。共享余额、今日实扣、今日调用和待核验均可点击查看明细。发放额度可从右上角或「余额与发放」（`/quota`）进入。无调用记录时，工作台提供应用接入、额度准备和首次调用入口。

工作台通过只读接口 `GET /admin/v1/overview` 获取最近 5 笔调用和最近 30 天的结算汇总。今日调用按上海发起日计数，待核验覆盖全部日期。趋势与应用排行按上海入账日统计实扣点数，支持近 7 天和近 30 天，预占和释放不计入消费。应用排行只展示前 5 名，占比按全部应用计算。待核验调用与扫描后生成的对账差异分别展示。

在「用量与流水」打开「调用用量」，可从单笔详情查看计量、预占、实扣、估算依据与关联编号。点击缩略编号可以展开，复制按钮始终复制完整编号。列表按条件最多返回最近 200 笔，工作台汇总不受该限制。

### 应用接入

运营人员在管理台登记客服、会议纪要等业务应用。接入后，调用方可以发起 API 请求，并查询本应用的请求状态、结果和费用。

### API Key

每把 Key 绑定一个应用，运营人员可按应用签发和吊销。密钥明文只在签发时展示，之后可在列表里查看前缀和状态。

### 共享额度

应用共用一个额度账户。运营人员可以发放点数，查看还有多少额度可用、多少已冻结。请求发往上游前，QuotaX 会先按预计最高费用预占额度。余额不足时，系统会拒绝这笔调用。

### 应用限流

启用后，同一应用的所有 Key、路由和演示调用共用一个 Redis 令牌桶。默认可连续发起 20 次新调用，之后每 100 毫秒补充一次。超限返回 HTTP 429 和 `RATE_LIMIT_EXCEEDED`，本次拒绝不会预占点数。调用方按 `Retry-After` 指定的秒数等待后，使用原幂等键和相同参数重试。查询与已入库请求的重放不消耗令牌。

### 调用计量

按次接口使用固定单价。按 Token 计费的接口以回执为准，分别计算输入和输出 Token 的费用。

### 额度结算

拿到成功回执后，从预占额度中扣除实际费用，再把这笔预占剩下的点数转回可用额度。确认调用无需扣费时，全额释放该笔预占。

### 异常恢复

调用超时、回执缺失或费用超过预占时，先保留这笔冻结额度。后台继续核验回执，确认结果后再结算或释放。

### 用量查询

运营人员可以按应用、日期和状态筛选调用，查看每笔请求的用量、预占额度和实扣点数。

### 额度流水

发放、预占、结算和释放都会留下流水。每条记录保留变更前后的余额，可以查清这笔操作改了多少点数。

### 日账单

按入账日汇总各应用的费用。打开一笔账单明细，就能查到对应的请求、回执和结算流水。影响账单金额或明细的差异通过复核后，账单才会发布。

### 自动对账

系统核对上游回执、请求状态、结算流水和账单汇总。发现金额不符、记录缺失或重复扣费时，生成差异待办。

### 差异待办

运营人员可以打开差异记录查看关联凭证，跟进超期请求和有争议的费用，并记录复核结论。

## 技术亮点

### 数据库事务

共享余额、请求状态和额度流水在同一事务内更新。一笔账务操作成功时，相关记录一起生效。

### 共享账户行锁

处理预占时，先锁定共享账户记录，再读取余额。并发请求据此使用更新后的可用额度，避免重复占用同一笔点数。

### 幂等处理

额度发放按操作号去重，API 调用按应用和请求号去重。用原编号和相同参数重试时，系统返回已有记录。复用原编号提交不同参数会返回冲突。出账任务和对账任务重复执行时，也分别复用当天的账单和已有的差异待办。

### 计价快照

预占时保存当时的计价规则。即使单价中途调整，结算仍会用原来的规则和回执中的实际用量算出费用。

### 整数点数

额度用整数点数计算。接口传十进制字符串，前端读取大额点数时可以保留完整精度。

### 调用状态

一笔调用可以处于处理中、待核验、已结算或已释放。恢复任务用原请求号核验回执，单笔预占最多完成一次结算或释放。

### 结算入账日

日账单以实际结算发生的上海时间日期为准。比如请求在午夜前发起、次日结算，明细保留原调用时间，扣费计入次日账单。

### 运营会话

运营接口通过登录会话识别操作人，写操作校验 CSRF Token。

### API Key 鉴权

调用方通过 Bearer API Key 鉴权。服务端存储 Key 的 SHA-256 摘要，按摘要匹配应用，再将查询范围限定在该应用内。

## 技术栈

| 层级               | 技术                                                    |
| ------------------ | ------------------------------------------------------- |
| 后端               | Java 21、Spring Boot 3.5、Spring Security、Maven 多模块 |
| 数据库             | MySQL 8.4、MyBatis-Plus、Flyway                         |
| 分布式限流         | Redis 7.4、Spring Data Redis、Lua                      |
| 异步通知           | MySQL 事务消息表、本地线程或 Apache RocketMQ 5.x       |
| 前端               | Vue 3、Vue Router 4、TypeScript 5、Vite 8               |
| 接口文档与健康检查 | Springdoc OpenAPI、Swagger UI、Spring Boot Actuator     |
| 容器与代理         | Docker Compose、Nginx                                   |

## 本地开发

默认使用 Mock，摘要和分类均可在本地模拟。模拟回执保存在进程内，演示超时恢复期间请保持后端运行。切换上游前请处理完未决的模拟回执。

要使用 DeepSeek，在准备好 MySQL 后用 Windows PowerShell 5.1 或 PowerShell 7 执行 `.\scripts\start-deepseek.ps1` 启动后端，前端按下文单独启动。也可在 Compose 的 `.env` 中设置 `QUOTAX_PROVIDER_TYPE=deepseek` 和 `DEEPSEEK_API_KEY`。重启后重新登录管理台，进入「AI 调用」，使用 QuotaX 应用 Key 进行摘要或分类。所有新业务调用都会将正文发送至 DeepSeek 并可能产生费用。详见[DeepSeek 配置和验收](docs/deepseek-preparation.md)。

Compose 默认启用限流。单独启动后端时默认关闭，设置 `QUOTAX_RATE_LIMIT_ENABLED=true` 即可启用，默认连接本机 Redis 的 6379 端口。所有后端实例需连接同一 Redis 库，可通过 `SPRING_DATA_REDIS_HOST`、`SPRING_DATA_REDIS_PORT` 和 `SPRING_DATA_REDIS_PASSWORD` 配置。使用 `QUOTAX_RATE_LIMIT_CAPACITY` 和 `QUOTAX_RATE_LIMIT_REFILL_INTERVAL_MS` 调整桶容量和补充间隔。

Redis 不可用时，后端记录告警并按实例执行本地限流，集群总放行量可能增加。5 秒后有新请求时重试 Redis。详见[限流开发文档](docs/redis-rate-limit-development.md)。

管理台的「调用演示」默认关闭。需要演示时，在 Compose 的 `.env` 中设置 `QUOTAX_DEMO_ENABLED=true`，或在本地启动后端前执行 `$env:QUOTAX_DEMO_ENABLED = 'true'`。演示会实际修改共享账户和流水，请使用独立测试库。

### AI 调用费用预估与额度预占

在 DeepSeek 模式的「AI 调用」填写正文即可自动试算。页面显示预计输入、输出上限、共享余额、预占点数和供应商参考费用。试算只将参数发送至 QuotaX，无需应用 Key，不派发模型请求、不消耗业务限流令牌、不冻结额度。

余额不足时可降低摘要输出上限，或另开「余额与发放」补充点数后点击「刷新试算」。业务调用仍需应用 Key，实际预占以提交时的账户事务为准。遇到网络中断请用原幂等键重试，已有请求号时只查询状态。详见[费用预估与额度预占开发文档](docs/call-estimate-development.md)。

### 成本分析仪表盘

在管理台打开「成本分析」，默认显示最近 7 个上海调用日。可选近 30 天、近 90 天，或自定义最长 90 天的区间，并按应用和请求模型筛选。指标与前一个等长区间对比，命中率展示百分点变化。展开异常提示可按日期定位相关明细。趋势图可切换估算费用、调用数和缓存命中率。选中日期后点击「查看当日明细」即可核对单笔请求。

费用按已结算调用的历史人民币快照汇总，缺少依据的调用单独计数。应用排行展示前 10 名，费用占比以全部匹配记录的估算总额为分母。缓存命中率按有效输入 Token 加权。Mock 和提交前试算不计入统计。接口与验收示例见[成本分析仪表盘开发文档](docs/cost-analysis-development.md)。

### 成本预算与预警

Flyway V9 增加日预算版本和站内预警。首次启动没有业务预算。在管理台「成本管理 → 成本预算」（`/cost-budget`）选择预算范围，点击「设置日预算」，填写正数人民币金额和 1 至 99 的整数提醒比例。费用按上海调用发起日统计。设置从当天生效，立即检查当天已产生的费用，过往日期沿用当日最后生效的版本。

Flyway V11 增加应用预算，已有版本仍属于共享预算。在「应用与 Key」选中应用后点击「查看应用预算」，也可从成本预算页的「预算范围」切换。

- **共享预算**覆盖全部应用。**应用预算**单独检查该应用的估算费用。两者可分别设置、暂停或恢复。该应用的费用仍计入共享预算，一笔调用可能同时触发两条不同范围的预警。
- 供应商账单未区分应用，确认费用只参与共享预算的检查。应用预算不改变共享点数余额、扣费规则或调用权限。
- 共享预算页列出团队所有预警。单应用页只列出该应用的预警，侧栏始终显示全团队未读数。设置记录只比较同一范围的版本，版本号跨应用统一分配，可能不连续。

- 本地估算沿用成本分析的已结算快照，排除 Mock、缺价和未结束的请求。供应商费用只有在整日账单确认后才参与检查。两种费用分别比较，不相加，不把未知费用记为零。
- 例如日预算 100 元、提醒比例 80% 时，达到 80 元提醒一次，达到 100 元再提醒一次。首次检查就达到 100 元时只发预算用尽提醒。费用日期、预算版本、费用依据和提醒级别共同去重，已读不会重发。
- 「立即检查」可补查指定日期。暂停期间不产生新预警，仍可核查历史记录。预警不会阻断模型调用，也不修改内部点数、流水或供应商账单。
- 「设置记录」按版本从新到旧列出每次修改的设置人、时间、生效日和变更前后的金额、提醒比例及启停状态。点击预警详情中的预算版本，可以只查看该版本及更早的设置。
- 默认每 60 秒检查含今天的最近 7 个调用日的估算费用，以及此前 90 个完整自然日的供应商确认费用。更早的日期可手动补查。通过 `QUOTAX_COST_BUDGET_DELAY_MS` 修改扫描间隔，`QUOTAX_COST_BUDGET_SCAN_ENABLED=false` 只关闭后台扫描，保留保存时检查和手动检查。预算报告中的 `monitoringEnabled` 表示当前预算是否启用，`autoScanEnabled` 表示后台扫描配置是否开启。

Flyway V10 增加预警核查和处置记录。预警由运营团队共享，导航栏每分钟刷新未读数。预警列表覆盖所有日期，点击费用日期可查看该日最新统计。

1. 点击「核查处理」查看触发时的预算、阈值和超支金额。新产生的估算预警保留费用最高的 10 个应用和全部模型，两个维度的占比都以触发总额为分母。点击应用或模型可在新标签页查看该日最新调用明细。确认费用预警只显示原账单版本的模型构成，可打开只读原账单。后续更正账单不改变原预警。
2. 查看详情不会自动标为已读。「标为已读」只记录首次阅读人和时间。通过「待处理」可找到已经阅读但仍需跟进的预警。升级前的预警保留阅读状态，初始均待处理，历史估算预警不补造来源明细。
3. 核实费用后填写 1 至 500 字的处置说明，点击「完成处理」。系统同时标记已读，保存处理人、时间和说明。「查看记录」可回看结果。请勿在说明内填写密钥或请求正文。

所有预算接口使用运营会话，POST 需要 CSRF 令牌。首次设置示例为 `{"version":0,"dailyCny":"100","warningPercent":80,"enabled":true}`。金额使用十进制字符串，最多 26 位整数和 12 位小数。更新时使用该范围的当前版本，配置冲突返回 409。

在预算查询、保存、设置记录、补查和预警列表接口上使用可选查询参数 `appId` 选择已登记的应用，如 `POST /admin/v1/cost-budget?appId={应用编号}`。请求体只包含上述四个字段。省略 `appId` 时预算接口使用共享范围，预警列表则包含所有范围。未知应用返回 404。

#### 预算执行报表

在成本预算页选定范围和日期，点击「执行报表」。默认展示截至所选日期的 7 天。快捷按钮按上海今天计算近 7 天、近 30 天、本月或上月，也可输入最长 90 天的区间。共享预算可以切换本地估算和供应商确认费用，应用预算只显示本地估算。

- 计划预算按每天最后生效且已启用的日预算累加。费用、对应预算和使用率只统计已启用且对应费用有金额的日期。已知零元参与比较，缺少金额的日期保留在明细中。
- 累计超支只累加每日超过预算的金额，刚好用尽预算不算超支。例如两天预算各 100 元，分别花费 120 元和 60 元，区间使用率为 90%，超支 1 天，累计超支 20 元。
- 「仅看超支」只筛选每日明细，区间合计保持不变。点击日期可回看当日预算。导出 CSV 使用已查询的费用依据和当前可见日期，保留十进制精度，未知金额留空。查询和导出均不会触发预警。

#### 预算接口

| 运营接口 | 用途 |
| --- | --- |
| `GET /admin/v1/cost-budget?date=2026-12-25` | 查询当日预算、两种费用、使用率和剩余预算，省略日期默认今天。负剩余金额表示超支 |
| `GET /admin/v1/cost-budget/execution?startDate=2026-12-01&endDate=2026-12-25` | 查询区间计划预算、执行合计和每日明细。可指定 `appId`，起止日期均包含在内，结束日期不能晚于上海今天 |
| `POST /admin/v1/cost-budget` | 保存或暂停预算，重复保存相同配置沿用原版本 |
| `GET /admin/v1/cost-budget/history?throughVersion=7` | 从指定版本向前查询最多 20 条设置记录，省略版本时从最新开始。用返回的 `nextVersion` 继续查询，为空时已经到底 |
| `POST /admin/v1/cost-budget/check?date=2026-12-25` | 主动检查指定日期，省略日期默认今天 |
| `GET /admin/v1/cost-budget/alerts?unresolvedOnly=true&page=1` | 查询待处理预警，每页 20 条。仅未读用 `unreadOnly=true`。返回所选范围的未读和待处理数，另附团队未读数 `globalUnread` |
| `GET /admin/v1/cost-budget/alerts/unread-count` | 查询运营团队共享的未读数 |
| `GET /admin/v1/cost-budget/alerts/{id}` | 查询预警、原始费用来源和处置说明 |
| `POST /admin/v1/cost-budget/alerts/{id}/ack` | 标为已读，保留首次阅读人和时间 |
| `POST /admin/v1/cost-budget/alerts/{id}/resolve` | 提交 `{"note":"已核实日报任务的集中调用"}`。同一人重复提交相同说明返回已有结果，其他提交返回 409，不覆盖处置记录 |

### 异步预警通知

Flyway V12 新增事务消息表。默认只产生站内预警。配置以下环境变量并重启后，新产生的共享预算和应用预算预警会异步发送给一个通用 JSON Webhook。历史预警不补发。请先在测试环境验证接收端的鉴权及去重逻辑。

| 环境变量 | 用途 |
| --- | --- |
| `QUOTAX_MESSAGES_ENABLED` | 设为 `true` 开启入队和后台投递，默认 `false` |
| `QUOTAX_MESSAGES_TRANSPORT` | 默认 `local`，由本地后台线程投递。设为 `rocketmq` 时通过队列发布和消费 |
| `QUOTAX_MESSAGES_WEBHOOK_URL` | 开启时必填。HTTPS 接收地址，本机测试允许 `http://127.0.0.1:端口/路径` |
| `QUOTAX_MESSAGES_WEBHOOK_TOKEN` | 可选。设置后以 `Authorization: Bearer <令牌>` 发送，请通过部署环境注入 |

每条预警与消息在一个事务中写入。后台线程每批最多领取 20 条，批次间隔 2 秒。逐条提交领取事务后再发送 HTTP POST，超时 5 秒，不跟随跳转。接收端应在持久化后返回 HTTP 2xx，其他响应视为失败。请求示例为

```json
{
  "id": "c7387adb-38b9-4b8f-b8a9-2ee7aed51c78",
  "event": "COST_ALERT",
  "date": "2026-12-26",
  "appId": null,
  "budgetVersion": 1,
  "basis": "ESTIMATED",
  "level": "WARNING",
  "thresholdPercent": 80,
  "dailyCny": "10.000000000000",
  "amountCny": "8.000000000000",
  "billVersion": null,
  "triggeredAt": "2026-12-26T01:00:00Z"
}
```

- `appId` 为空表示共享预算，`basis` 区分本地估算 `ESTIMATED` 和供应商确认 `CONFIRMED`。金额使用十进制字符串。通知只包含触发时的依据，不改变预警的已读、处置状态或内部扣点。
- 接收端须按 HTTP 头 `Idempotency-Key` 去重，它与预警 `id` 一致。进程退出或回执丢失时可能重复请求。失败后依次等待 10 秒、1 分钟、5 分钟、15 分钟，每轮共 5 次机会。中途退出的任务在 60 秒后可重新领取，耗尽次数标为 `FAILED`。
- 关闭开关后不再创建或派发消息，已入队记录保留。重新开启后会使用当前接收地址处理积压，切换接收方前请确认其有权接收这些数据。

#### 查看投递记录

打开「成本管理 → 成本预算」，在预警筛选旁点击「投递记录」。共享预算显示全团队记录，切到单应用后只显示该应用。可按投递状态筛选，点击「查看预警」回看触发依据。抽屉可见且当前页有未完成的消息时，每 10 秒刷新一次。

1. 选择「投递失败」，查看最近错误和本轮尝试次数。点击消息编号可展开或复制，方便在接收端查找。
2. 修复接收端或队列问题后，先确认接收端未处理这条消息，再点击「重试 → 确认重试」。
3. 在「全部状态」中查看结果和最近操作人。关闭异步通知时只能查看历史记录。

#### 投递记录与重试接口

使用运营会话访问，POST 需要 CSRF 令牌。

| 接口 | 用途 |
| --- | --- |
| `GET /admin/v1/messages` | 可选 `page`（从 1 开始，每页 20 条）、`appId`、`status`。未指定应用时返回全团队。按入队时间倒序，`failed` 始终是所选范围的失败总数 |
| `POST /admin/v1/messages/{id}/retry` | 请求体传当前行的 `{"retryCount":0}`，仅允许重试当前轮次的失败消息。返回 204 表示已重新排队。关闭外发、状态或轮次变化时返回 409 |

`PENDING` 为待投递或等待重试，`PUBLISHING` 为已领取，`PUBLISHED` 为已发布待消费，`SENDING` 为正在请求 Webhook，`SENT` 为接收端已确认，`FAILED` 为自动尝试已耗尽。人工重试沿用原消息编号，重置本轮尝试次数，保留最近一次错误直至送达，记录操作人、时间和累计人工重试次数。遇到超时请先按消息编号核实接收端记录。

#### RocketMQ 投递

1. 按 [Apache RocketMQ Java 客户端说明](https://rocketmq.apache.org/zh/docs/sdk/02java/) 准备启用 gRPC Proxy 的 RocketMQ 5.x 集群，创建专用普通消息主题和消费组。默认名称为 `QuotaXNotifications` 和 `QuotaXWebhook`，可通过 `QUOTAX_ROCKETMQ_TOPIC`、`QUOTAX_ROCKETMQ_GROUP` 修改。不同环境使用独立主题和消费组，同一组的实例须共用业务库和接收端。
2. 在开启异步通知并配置 Webhook 的基础上设置 `QUOTAX_MESSAGES_TRANSPORT=rocketmq` 和 `QUOTAX_ROCKETMQ_ENDPOINTS=代理主机:端口`。使用 gRPC 代理端口，勿填 NameServer 地址。Compose 仅传入连接配置，集群单独部署。
3. 默认启用 TLS。本地明文代理可设置 `QUOTAX_ROCKETMQ_SSL=false`。如需鉴权，成对注入 `QUOTAX_ROCKETMQ_ACCESS_KEY` 和 `QUOTAX_ROCKETMQ_SECRET_KEY`。

后台线程先订阅再发布。初始连接失败时每 30 秒重连，待发任务保留。队列只传预警编号和本次领取凭据，消费端按凭据原子领取并读取本地快照。发布成功仅表示队列已接收，收到 Webhook 的 HTTP 2xx 才记为已送达。发布超时、消费超时或缺少回执均可用原预警编号重投。数据库异常由队列重投，接收端失败由消息表统一安排重试。

联调测试需同时配置下方 MySQL 测试变量。在独立本地明文代理上预建普通主题 `QuotaXTest` 和消费组 `QuotaXTestGroup`，设置 `QUOTAX_TEST_ROCKETMQ_PORT` 为 gRPC 端口，在 `backend` 运行 `.\mvnw.cmd test "-Dtest=MessageDeliveryTest" "-Dsurefire.failIfNoSpecifiedTests=false"`。该用例向测试主题重复发布同一事件，Webhook 只连接随机本机端口。

### AI 模型成本管理

启动新版后端会自动执行 Flyway V7。运营登录后打开「模型成本」，按上海调用发起日、应用和请求模型查询 DeepSeek 的估算费用。点击明细金额可以查看计价时间、版本、来源和三项单价。「用量与流水 → 调用用量」也显示缓存用量和单笔估算。

- 每笔成本为（命中输入量 × 命中价 + 未命中输入量 × 未命中价 + 输出量 × 输出价）÷ 1,000,000。单价按人民币元计，金额保留最多 12 位小数。缓存拆分来自 [DeepSeek 回执](https://api-docs.deepseek.com/zh-cn/api/create-chat-completion/)。
- 首版按 [DeepSeek 价格表](https://api-docs.deepseek.com/zh-cn/quick_start/pricing/) 在 2026-12-21 的报价初始化。周一至周五上海时间 09:00–12:00、14:00–18:00 按高峰计，含起点、不含终点。周末及节假日全天按空闲计。节假日按[国务院办公厅公布的 2027 年放假区间](https://gaj.wuhan.gov.cn/jmzx/gwyxx/202611/t20261106_2875651.html)估算，周末调休上班仍按空闲计。后续年度需更新 `ModelCostConstants` 日历才能估算工作日高峰。
- 选价优先使用模型生成时间，缺失时使用调用发起时间。价格版本由模型和上海生效日标识，持续至下一版本生效。运营可在「价格版本」复制已有价格，填写未来日期和来源后发布。单价不自动同步，已发布的版本不可覆盖。
- 每日总额只包含用量完整且已结算的真实调用。历史缺少缓存明细、模型不匹配、缺价或日历不确定时显示“依据不足”。待核验、已释放和处理中调用不计入总额，Mock 不进入成本报表。没有可估算记录时金额为空。供应商确认费用需另行核对，内部点数、预占和按入账日生成的日账单仍按原规则处理。
- 运营接口为 `GET /admin/v1/model-costs?date=2026-12-21`（可选 `appId`、`modelName` 和从 1 开始的 `page`），以及 `GET`、`POST /admin/v1/model-costs/prices`。写请求沿用运营会话和 CSRF 校验。

### 供应商账单核对

Flyway V8 增加供应商账单、版本和核对明细。后端按**一个 DeepSeek 账号、上海调用发起日、请求模型**核对人民币费用。先从供应商账单中筛出本部署对应的用量，按模型汇总输入、输出 Token 和人民币费用，再通过运营接口提交完整的一天。部署共用多个供应商账号、跨时区账单或其他系统共用同一个 Key 时，须先确认数据范围可比。

在管理台「成本管理 → 供应商账单」打开核对页面（`/provider-bills`）。默认显示最近 30 个完整的上海自然日，可按日期区间和「仅待复核」筛选。费用合计只统计筛选结果中有供应商金额的日期。

1. 点击「导入账单」，手动填写或下载 JSON 模板并替换样例。读取文件后先检查日期和明细，再点击「导入并核对」。当天无供应商记录时，移除所有行并勾选空账单确认。
2. 点击「查看明细」，按模型对比金额与输入、输出用量。「查看本地调用」会带着账单日期和请求模型打开模型成本页。
3. 若有未结束的调用，先处理调用再点击「重新核对」。其他差异核实后，点击「复核差异」填写依据并确认。
4. 修正导入数据时从当前版本打开「更正账单」，保留未变动的明细。通过版本下拉框查看以往的核对证据和处理记录。

文件导入支持不超过 1 MB 的标准化 JSON 或 UTF-8 CSV。供应商原始文件须先按模板整理，不直接读取 ZIP 或任意原始列。不要提交账号、API Key、请求正文或原始回包，也不要使用账户余额变动推算费用。所有接口使用运营会话，POST 请求需要 CSRF 令牌。

#### 导出供应商账单

在管理台按需下载 CSV，浏览器只使用当前已加载的数据。修改日期或核对状态后，请先重新查询再导出。

| 入口 | 内容 |
| --- | --- |
| 账单列表「导出汇总 CSV」 | 当前查询命中的每日账单、版本、费用、待复核项与状态。文件名包含已查询的首尾日期，仅待复核时带 `-open` |
| 账期检查「导出问题 CSV」 | 当前问题筛选下每个日期一行，包括涉及的模型及本地调用数。未导入账单时版本为空 |
| 账单详情「导出明细 CSV」 | 当前查看的版本，包含双方金额、差额、Token、核对结果、复核人和依据。历史版本和预警关联版本不会切换到最新版 |

CSV 使用带 BOM 的 UTF-8 编码，未知值留空，零值和负差额保留原意。电子表格打开长整数或极小金额时，请按文本导入对应列以避免自动舍入。复核信息仅供授权人员查阅。导出报表与下面的批量导入模板用途不同。

#### 账期检查

选择已结束的上海自然日，点击「检查账期」。一次最多检查 90 天，覆盖所选日期的全部状态，忽略列表中的「仅待复核」筛选。可以按问题类型筛选，处理完会刷新同一账期。

| 问题 | 识别依据 | 处理方式 |
| --- | --- | --- |
| 未导入账单 | 当日有已结算或尚未结束的 DeepSeek 调用，但还没有供应商账单 | 点击「补录账单」，补录日期已固定。核实供应商确实无明细后可提交空账单 |
| 本地用量变化 | 导入后新增、释放了调用，或模型、费用、用量等核对依据有变化 | 点击「查看并重核」，核对当前版本后主动点击「重新核对」 |
| 差异待复核 | 当前版本的本地依据仍有效，存在尚未复核的模型差异 | 点击「查看差异」，先处理未结束的调用，再复核或更正 |

检查使用最新一版账单，按日期倒序列出问题日和涉及模型，每天只列一行。用量变化优先于旧版差异。Mock、已释放调用以及双方都无记录的日期不会单独触发漏账。检查本身不创建空账单、不发布新版本，也不改变原确认费用、预算或额度。

若当前结果中至少有两天「本地用量变化」，可点击「批量重核」，勾选要更新的日期后确认。每批最多选 31 天，首尾日期须在同一个最长 90 天的检查范围内。

- 只重算所选日期的本地用量，保留供应商原始金额和 Token。依据相同的模型保留已有复核结果，整日无变化时不生成新版本。
- 回执列出每日版本、费用和待复核状态。未勾选的日期维持原状。任意一天版本已变化或不存在时，整批返回 HTTP 409，请刷新账期后重新选择。
- 批量重核接口只需提交检查时的日期和版本，例如 `{"bills":[{"date":"2026-12-21","version":1},{"date":"2026-12-22","version":2}]}`。响应中的 `updatedCount`、`unchangedCount` 和 `bills` 分别表示已更新天数、未变天数和每日结果。

#### 批量导入

点击「批量导入」下载 CSV 表头。按日期和请求模型各填一行，提交前核对每日金额和 Token。为避免电子表格舍入，金额和 Token 列请按文本保存，日期按 `YYYY-MM-DD` 填写。

```csv
provider,currency,date,modelName,billedCny,inputTokens,outputTokens
deepseek,CNY,2026-12-21,deepseek-flash,0.000453,129,81
deepseek,CNY,2026-12-22,deepseek-flash,0.00051,144,91
```

- 文件在浏览器内校验与预览，确认后只发送整理好的日账单。每批首尾日期合计最多 31 天，每天最多 100 个模型。跳过未提供的日期，同日同模型重复时提示文件行号。
- 同内容重传保留历史版本与复核记录。任一天与已有账单冲突，整批回滚，返回 HTTP 409 和冲突日期。需要更正或提交空账单时使用单日操作。
- 接口请求体为 `{"bills":[...]}`，数组元素与下方单日导入格式一致，每天只出现一次，`lines` 非空，不携带 `replacesVersion`。回执包含新增天数 `importedCount`、未变天数 `unchangedCount` 和按日期升序的 `bills` 核对概览。

#### 核对接口

| 接口 | 用途 |
| --- | --- |
| `POST /admin/v1/provider-bills` | 导入已结束的上海自然日并立即核对，返回当日完整结果 |
| `POST /admin/v1/provider-bills/batch` | 在同一个事务内导入和核对多日账单，返回批量回执 |
| `POST /admin/v1/provider-bills/batch/recheck` | 按检查时的账单版本，批量更新选中日期的本地核对依据 |
| `GET /admin/v1/provider-bills/audit?startDate=2026-12-01&endDate=2026-12-25` | 检查账期，返回本地调用天数、导入天数和问题日（`MISSING`、`CHANGED`、`OPEN`） |
| `GET /admin/v1/provider-bills?startDate=2026-12-01&endDate=2026-12-25&openOnly=true` | 按日倒序查询当前版本，最多 90 天，省略 `openOnly` 返回全部已导入日期 |
| `GET /admin/v1/provider-bills/2026-12-22` | 查看模型明细、差异和复核记录，可加 `?version=1` 查历史版本 |
| `POST /admin/v1/provider-bills/2026-12-22/recheck` | 无需请求体，按当前供应商账单重新汇总本地证据 |
| `POST /admin/v1/provider-bills/2026-12-22/review` | 确认单个模型的差异，保存运营人员、原因和时间 |

以下为导入样例，金额和 Token 数均使用十进制字符串。金额最多 12 位小数，不提前舍入到分。一天最多 100 个模型，同名模型只能出现一次。`lines: []` 表示供应商在该日没有任何明细，可用来发现仅本地存在的调用。

```json
{
  "provider": "deepseek",
  "currency": "CNY",
  "date": "2026-12-22",
  "lines": [
    {"modelName": "deepseek-flash", "billedCny": "0.000453", "inputTokens": "129", "outputTokens": "81"}
  ]
}
```

同日重复导入相同内容返回已有结果。更正时提交完整账单并在顶层增加 `"replacesVersion": 1`，数字取当前版本号。更正或重新核对导致证据变化时生成新版本，未变化的模型沿用复核记录。旧版本或相互冲突的操作返回 409。

本地汇总排除 Mock 和已释放请求。逐模型比对供应商金额 `billedCny`、历史估算 `estimatedCny` 和输入输出用量。`deltaCny` 等于供应商金额减去估算金额，无法比较时为 `null`。金额及用量均一致的明细标为 `MATCHED`。待处理明细标为 `OPEN`，可同时存在以下差异。

| 差异 | 处理方式 |
| --- | --- |
| `PENDING` | 仍有未结束或待核验的调用。先完成调用处理，再执行重新核对 |
| `INCOMPLETE` | 已结算调用缺少金额或用量，不以部分汇总代替完整依据 |
| `MISSING_PROVIDER`、`MISSING_LOCAL` | 一侧缺少模型明细，检查账期、模型映射及账号范围 |
| `AMOUNT_MISMATCH`、`USAGE_MISMATCH` | 核查费用、价格版本或 Token 差异 |

核实后向复核接口提交 `{"version":1,"modelName":"deepseek-flash","reason":"已与供应商核实跨日归属"}`。复核后状态为 `REVIEWED`，原差异仍可查询。明细的 `confirmedCny` 仅在自动匹配或人工确认后取供应商金额。缺少供应商金额时始终为空。整日确认金额要求全部模型均有金额且无待处理差异。核对结果不会分摊到单笔请求，也不会改动内部点数、冻结、流水、日账单或原始成本快照。

### 使用 Docker Compose

安装 Docker 和 Docker Compose。首次启动前，在仓库根目录将 `.env.example` 复制为 `.env`，填写 `QUOTAX_DB_PASSWORD` 和 `QUOTAX_OPERATOR_PASSWORD`。运营用户名默认为 `Havertz`，可通过 `QUOTAX_OPERATOR_USERNAME` 修改。

```powershell
Copy-Item .env.example .env
```

保存配置后，在仓库根目录运行以下命令。Compose 会启动 MySQL、Redis、后端和管理台。

```sh
docker compose up --build
```

服务启动后可访问 [运营管理台](http://localhost:8080)、[Swagger UI](http://localhost:8080/swagger-ui/index.html) 和 [健康检查](http://localhost:8080/actuator/health)。

### Windows 分别启动前后端

准备 JDK 21、MySQL 8.4 和 Node.js 20.19+（20.x）或 22.12+。在本机 MySQL 中执行以下 SQL，使用你自己的数据库密码替换示例值。

```sql
CREATE DATABASE quotax CHARACTER SET utf8mb4;
CREATE USER 'quotax'@'127.0.0.1' IDENTIFIED BY 'replace-with-your-db-password';
GRANT ALL PRIVILEGES ON quotax.* TO 'quotax'@'127.0.0.1';
```

在仓库根目录打开 PowerShell，设置凭据并启动后端。若数据库连接地址或用户名与默认值不同，可设置 `QUOTAX_DB_URL` 或 `QUOTAX_DB_USER`。

```powershell
$env:QUOTAX_DB_PASSWORD = Read-Host 'QuotaX 数据库密码'
$env:QUOTAX_OPERATOR_PASSWORD = Read-Host '运营登录密码'
Set-Location backend
.\mvnw.cmd package
java -jar .\quotax-server\target\quotax-server.jar
```

另开一个终端，从仓库根目录启动前端。

```powershell
Set-Location frontend
npm.cmd ci
npm.cmd run dev
```

打开 [开发管理台](http://localhost:5173)。Vite 将接口请求代理到本机的 8080 端口。

### 管理台演示

从空测试库开始，开启演示模式后登录管理台，在「应用与 Key」创建应用，再到「余额与发放」发放 100 点。在「调用演示」选择该应用，依次点击以下预设和「发起演示调用」。

| 操作 | 预期结果 |
| --- | --- |
| 正常摘要扣费，再用同一请求号提交 | 预占 30 点，实扣 18 点，重试后可用仍为 82 点 |
| 明确失败释放 | 预占全额退回，可用 82 点，冻结 0 点 |
| 超时待恢复 | 可用 52 点，冻结 30 点。默认约 30 至 60 秒后刷新「用量与流水」，确认已结算，可用 64 点 |
| 按次分类扣费 | 实扣 5 点，可用 59 点 |
| 实算超预占 | 打开「对账待办」，点击「立即对账」，核对原算 35 点、预占 30 点，填写原因后按上限结算。可用 29 点，冻结 0 点 |

在「日账单」查看今日明细，用请求号和结算流水号核对「用量与流水」。同一上海入账日完成上述操作时，合计扣费 71 点，共四笔结算。

### 自动化验证

在 Windows 中可以从仓库根目录用 PowerShell 7 检查准备提交的文件或最新提交。需要 Git、`tar.exe`、JDK 和 Node.js。先暂存本次修改和新增文件，再检查暂存区，可提前发现本机有源码但提交中漏掉文件的问题。

```powershell
.\scripts\check-build.ps1 -Staged
.\scripts\check-build.ps1
```

第一条检查 Git 暂存区，第二条检查 `HEAD`。脚本将同一份快照解包到临时目录，执行 Maven 测试与打包、`npm ci`、前端测试、类型检查和生产构建。任何步骤失败或检查期间快照改变都会报错。脚本不会切换分支、暂存文件、提交或推送。

已缓存 Maven Wrapper、Maven 和 npm 依赖时可加 `-Offline`。MySQL 和 Redis 测试沿用下方环境变量，未配置对应服务时会跳过相关集成测试。

在 `backend/` 执行 `.\mvnw.cmd test` 运行计价、网关限流和故障降级测试。Redis 和 MySQL 集成测试默认跳过。使用独立的本机 Redis 时，在测试前设置 `$env:QUOTAX_TEST_REDIS_PORT = '6379'`，可额外验证两个客户端并发争用令牌、应用隔离、补充和过期。

要验证并发预占、重复结算、失败释放、跨日恢复、账单差异和审批审计，先在独立的本机 MySQL 8.4 实例中创建专用账号，授权范围限定为测试库前缀。

```sql
CREATE USER 'quotax_test'@'localhost' IDENTIFIED BY 'replace-with-your-test-password';
GRANT ALL ON `quotax\_test\_%`.* TO 'quotax_test'@'localhost';
```

在 `backend/` 运行以下命令。测试通过 Flyway 初始化随机命名的 `quotax_test_<随机串>` 库，每个用例结束后删除该库。测试使用独立的连接配置。

```powershell
$env:QUOTAX_TEST_DB_PORT = '3306'
$env:QUOTAX_TEST_DB_PASSWORD = Read-Host 'QuotaX 测试库密码'
.\mvnw.cmd test
```

在独立测试库上启动服务后，从仓库根目录运行以下命令。脚本使用当前终端的运营凭据，会创建测试应用、发放 100 点额度、执行扣费并生成和核对昨日账单。如果运营用户名有调整，也需设置 `QUOTAX_OPERATOR_USERNAME`。后端和脚本终端都启用 `QUOTAX_DEMO_ENABLED=true` 时，还会验证超预占审批。

```powershell
$env:QUOTAX_OPERATOR_PASSWORD = Read-Host '运营登录密码'
.\scripts\smoke.ps1
```

在 `frontend/` 下运行 `npm.cmd run build`，可执行前端类型检查和生产构建。
