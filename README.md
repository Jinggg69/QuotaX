# QuotaX

QuotaX 用于记录 API 调用的用量、预占和结算额度，并生成可核对的账单。

| 目录 | 用途 |
| --- | --- |
| `backend/` | Java 21、Spring Boot 后端的 Maven 父工程 |
| `backend/quotax-common/` | 共享常量 |
| `backend/quotax-pojo/` | DTO、数据库实体和接口响应对象 |
| `backend/quotax-server/` | Spring Boot 应用、业务模块和数据库迁移 |
| `frontend/` | Vue 3、TypeScript 管理台 |
| `docs/` | [首版需求文档](docs/requirements.md)与项目初步设计 |

前后端共用一个 Git 仓库。稳定版本保存在 `main`，首轮开发使用 `codex/quota-mvp`，验证通过后合并到 `main`。

## 第一阶段

管理台已接入运营登录、应用创建、API Key 签发与吊销，以及共享账户余额查询。额度发放、流水、调用、用量、账单和对账接口当前返回 `501 NOT_IMPLEMENTED`。迁移创建应用、密钥和初始余额为 0 的共享账户。

### Docker Compose

把 `.env.example` 复制为 `.env`，填写数据库密码和运营密码，然后启动。

```sh
docker compose up --build
```

启动后打开 [管理台](http://localhost:8080)、[API 文档](http://localhost:8080/swagger-ui/index.html) 或 [健康检查](http://localhost:8080/actuator/health)。默认运营用户名是 `operator`。Compose 将 MySQL 留在容器网络中，管理台绑定到本机。

### Windows 本机

需要 Java 21、MySQL 8.4 和 Node.js 22.12+。先在本机 MySQL 中为 QuotaX 创建独立的 `quotax` 库及 `quotax` 用户，并授予该库的迁移及读写权限。若数据库地址、端口、库名或用户名不同，设置 `QUOTAX_DB_URL` 和 `QUOTAX_DB_USER`。

```sql
CREATE DATABASE quotax CHARACTER SET utf8mb4;
CREATE USER 'quotax'@'127.0.0.1' IDENTIFIED BY 'replace-with-your-db-password';
GRANT ALL PRIVILEGES ON quotax.* TO 'quotax'@'127.0.0.1';
```

```powershell
$env:QUOTAX_DB_PASSWORD = Read-Host 'QuotaX 数据库密码'
$env:QUOTAX_OPERATOR_PASSWORD = Read-Host '运营登录密码'
Set-Location backend
.\mvnw.cmd package
java -jar .\quotax-server\target\quotax-server.jar
```

另开一个终端，从仓库根目录启动管理台。

```powershell
Set-Location frontend
npm.cmd ci
npm.cmd run dev
```

打开 [开发管理台](http://localhost:5173)。Vite 将 API 请求代理到本机的 8080 端口。首次运行时，Maven Wrapper 和 npm 会下载依赖。

### 验证与接手

在独立测试库上启动后端，从仓库根目录运行 `powershell -ExecutionPolicy Bypass -File scripts/smoke.ps1`。脚本从当前终端读取运营凭证，验证健康检查、登录、CSRF、应用创建、Key 签发与吊销、余额查询、鉴权隔离以及占位响应。脚本会在该库创建一个测试应用。前端用 `npm.cmd run build` 执行类型检查和生产构建。

| 模块 | 后续入口 |
| --- | --- |
| 额度 | `QuotaService` 实现余额、发放和流水查询，并承接预占、结算和释放事务。 |
| 调用、计价、回执 | `CallService` 编排调用并按 Key 绑定的应用查询。定价与上游边界在 `PricingPolicy` 和 `ProviderGateway`，演示入口在 `DemoController`。 |
| 恢复 | `RecoveryService` 是定时核验入口，后续接入扫描与调度。 |
| 账单与对账 | `BillingService` 实现用量、正式账单、当日预览和明细。差异规则及操作接入 `ReconciliationService`。 |

后续按需添加 Flyway 迁移，从 `V2` 开始引入预占单、回执、账本、账单与差异表。运营接口使用会话，写操作先从 `GET /admin/v1/session/csrf` 取得请求头。登录使用表单提交至 `POST /admin/v1/session/login`，登录成功后需要重新读取 CSRF Token。调用接口用 `Authorization: Bearer <key>`，发起调用还需传 `Idempotency-Key`。
