# DeepSeek 接入准备

当前后端只注册了 `MockProviderGateway`。摘要和分类继续在本地模拟。设置密钥或模型名不会让业务流量切换到 DeepSeek。以下两项检查可以独立进行。

## 1. 本地验证

使用 JDK 21 和 PowerShell 7.1 或更高版本。在仓库根目录运行以下命令。

```powershell
./scripts/check-deepseek.ps1
```

脚本用 Maven 离线模式运行报文、演示隔离和计价测试。无需密钥、MySQL 或 Redis。首次构建若缺少 Maven Wrapper 或依赖，先在 `backend` 执行 `.\mvnw.cmd test` 缓存依赖。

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

## 3. 正式接入时的验收清单

- [ ] 为 [Chat Completions](https://api-docs.deepseek.com/zh-cn/api/create-chat-completion/) 增加后端 HTTP 适配器。默认保持 Mock，显式启用真实模式时启动校验密钥和模型名。供应商密钥只在后端使用，日志不记录凭据、请求正文或完整回包。
- [ ] 在预占前按同一份模型请求估算输入。当前 `DeepSeekProtocol.estimateInputTokens` 按两条消息的 UTF-8 字节数加 64 的格式余量估算，尚未接入正式计价。该值是保守估值，无法保证覆盖所有用量。实扣以服务端回执为准，超预占沿用复核流程。
- [ ] 持久化供应商、模型及远端响应编号，保留本地派发编号。处理历史待核验请求时按原供应商核对，切换配置前先处理未决的 Mock 回执。
- [ ] 接入超时和错误处理。结果不明时保留冻结，禁止自动重发生成请求。核实供应商的查证能力，并为无法自动查证的请求准备可审计的人工处理路径。
- [ ] 在独立测试库使用非敏感样例进行一次真实摘要和分类联调。确认回执、点数和流水一致，同一应用重放相同幂等键及参数时不会再次请求模型。
