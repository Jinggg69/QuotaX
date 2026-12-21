# DeepSeek 配置和验收

默认 `QUOTAX_PROVIDER_TYPE=mock`。单独设置密钥不会启用 DeepSeek。选择 `deepseek` 后，所有应用的摘要和分类新请求都会发送到 [DeepSeek Chat Completions](https://api-docs.deepseek.com/zh-cn/api/create-chat-completion/)，并可能产生真实费用。切换前先确认数据可以外发，并处理完未决的 Mock 回执。多实例应统一配置后再接入流量。

## 启动真实模式

先按 [README](../README.md) 准备 JDK 21、MySQL 8.4、Node.js 及应用数据库，停止占用 8080 的旧后端。首次启动会执行 Flyway V6，保留历史调用并标为 Mock。以下两个命令分别在仓库根目录的两个 PowerShell 窗口执行。

```powershell
.\scripts\start-deepseek.ps1
```

如果平时从 IDEA 运行 `QuotaXApplication`，使用默认的本机 `127.0.0.1:3306/quotax` 和 `quotax` 用户，可运行 `.\scripts\start-deepseek.ps1 -UseIdeaConfig`。该选项从本机 `backend/.idea/workspace.xml` 读取此运行配置的数据库密码和管理台密码，在启动期间覆盖终端中的同名变量。DeepSeek 密钥仍由当前终端提供或隐藏输入。已有最新 JAR 时可以同时加 `-SkipBuild`。

脚本先构建 JAR，已有最新 JAR 时可加 `-SkipBuild`。它会优先读取当前环境中的数据库密码、管理台登录密码和供应商密钥，缺少时依次隐藏询问。脚本不读取 Compose 的 `.env`，也不把输入保存到文件。默认连接本机 3306 端口的 `quotax` 库，数据库账号为 `quotax`，管理台用户名为 `Havertz`。需要调整时先配置 `QUOTAX_DB_URL`、`QUOTAX_DB_USER`、`QUOTAX_OPERATOR_USERNAME`。

```powershell
Set-Location frontend
npm.cmd run dev
```

首次安装前端依赖时在 `frontend` 中运行 `npm.cmd ci`。打开 [本地管理台](http://localhost:5173/demo)。若使用 Docker Compose，在根目录 `.env` 配置以下参数及项目原有的两个密码，执行 `docker compose up --build`，访问 [Compose 管理台](http://localhost:8080/demo)。请勿分享展开后的 Compose 配置。

| 后端变量 | 默认值 | 用途 |
| --- | --- | --- |
| `QUOTAX_PROVIDER_TYPE` | `mock` | 设为 `deepseek` 启用真实调用 |
| `DEEPSEEK_API_KEY` | 空 | 真实模式必填，只提供给后端 |
| `DEEPSEEK_MODEL` | `deepseek-flash` | 也可选 `deepseek-v4-pro` |
| `DEEPSEEK_CONNECT_TIMEOUT` | `5s` | 必须为正，且不超过请求总时限 |
| `DEEPSEEK_REQUEST_TIMEOUT` | `45s` | 含读取响应正文，必须小于 60 秒 |

切回模拟时，停止脚本，使用 `QUOTAX_PROVIDER_TYPE=mock` 正常启动后端并重新登录管理台。切换不会改变已保存的计价快照或幂等记录。已有的 DeepSeek 待核验仍可人工处理。请勿用 `smoke.ps1` 测真实模型，该脚本仅适用于 Mock。

## 1. 本地验证

使用 JDK 21 和 Windows PowerShell 5.1 或 PowerShell 7。在仓库根目录运行以下命令。

```powershell
./scripts/check-deepseek.ps1
```

脚本用 Maven 离线模式运行本机 HTTP、报文、演示隔离和计价测试。无需密钥、MySQL 或 Redis。首次构建若缺少 Maven Wrapper 或依赖，先在 `backend` 执行 `.\mvnw.cmd test` 缓存依赖。

- 摘要请求使用独立的系统提示和用户正文，将 `maxOutputTokens` 映射到 `max_tokens`。分类请求限制输出为 32 Token，仅接受现有四个分类标签。
- 两种请求都关闭流式输出和思考模式。离线样例中，输入 80、输出 30 Token 的摘要按现有规则扣 140 点。同样用量的分类按次扣 5 点。这些都是测试数据，测试不会操作共享账户。
- 回包中的 `id` 属于供应商。本地回执沿用 QuotaX 派发时生成的 `providerRequestId`，两者不可互相替换。
- 截断、回复为空、用量缺失或不一致、分类越界时，转换器拒绝生成成功回执。此时不能推断供应商未计费。
- 管理台演示仍需开启 `QUOTAX_DEMO_ENABLED`。只有明确支持模拟场景的上游才会放行，其他上游在限流和预占前返回 403。

## 2. 可选的账号检查

在 [DeepSeek 开放平台](https://platform.deepseek.com/api_keys) 创建开发用 API Key。在仓库根目录运行以下命令，在本机隐藏输入提示中粘贴密钥。

```powershell
./scripts/check-deepseek.ps1 -CheckAccount
```

如果当前进程已有 `DEEPSEEK_API_KEY`，脚本直接读取它。不要把密钥放进命令行参数、前端、聊天、截图或版本库。脚本不会保存输入的密钥，也不会读取项目的 `.env`。这里使用供应商凭据，业务应用持有的 QuotaX Key 只能访问本项目。

脚本仅向 `https://api.deepseek.com` 发出两个 GET 请求，禁止重定向。

1. [模型列表](https://api-docs.deepseek.com/zh-cn/api/list-models/)中应包含 `deepseek-flash`。如需检查其他模型，在当前终端设置 `DEEPSEEK_MODEL`。
2. [余额查询](https://api-docs.deepseek.com/zh-cn/api/get-user-balance/)应返回 `is_available=true`。脚本不打印余额金额。

看到 `Account checks passed` 表示两项查询通过。HTTP 401 时检查密钥，模型缺失时核对名称和账号权限，余额不可用时在开放平台确认账户状态。检查不会调用模型，也无法验证实际生成质量、延迟或扣费。

## 3. 首次真实调用

1. 在「应用与 Key」创建测试应用并签发一个以 `qx_` 开头的应用密钥。在「余额与发放」确认共享账户有足够点数。建议在独立测试库先发放 1000 点做短文本测试。内部点数与供应商账户余额分开管理。
2. 进入「AI 调用」，粘贴 QuotaX 应用密钥。先选「文本分类」，输入“请帮我开一张发票”，点击「调用 DeepSeek」。预期分类为 BILLING，成功固定扣 5 点。选择「新建请求」后可以再试一段非敏感摘要。
3. 摘要按系统提示词和用户正文的 UTF-8 字节数加 64 估算输入，再加两倍输出上限进行预占。此估算不能保证覆盖所有模型用量。正常成功按回执输入 Token 加两倍输出 Token 扣点，多余预占退回。到「用量与流水」核对模型、远端编号、完成状态、耗时与流水。
4. 业务应用也可直接发送 `POST /v1/calls/summary`，请求体为 `{"text":"本周五上线。","maxOutputTokens":100}`。分类接口为 `POST /v1/calls/classify`，仅传 `text`。请求头使用 `Authorization: Bearer <QuotaX 应用 Key>`、`Content-Type: application/json` 和唯一的 `Idempotency-Key`。发生网络中断时沿用相同应用、幂等键和参数重试。有请求号时通过 `GET /v1/calls/{requestId}` 查询。

## 4. 异常核验

项目按 [上游错误码](https://api-docs.deepseek.com/zh-cn/quick_start/error_codes/) 将 400、401、402、422、429 视为生成前拒绝并释放额度，业务接口返回 502 和 RELEASED。其他非成功响应、超时、截断、回复异常及不可信用量会保留冻结并返回 202。不会自动重新生成，也不会用本地编号向 DeepSeek 猜测补单。

在「对账待办」点击「立即对账」，通过请求号、上游编号和用量信息核对供应商凭证。确认未计费可全额释放，确认已计费可补录用量，填写凭证依据后提交。补录只处理账务，不会找回丢失的生成正文。超出预占的费用仍需走上限审批。无法确定时保留待办，避免重复调用。操作人、原因、操作号与处理结果保存在审计记录中。
