# QuotaX 开发约定

- 新增或修改方法时，在方法声明前加一条简洁的中文注释，说明方法的用途或关键业务行为。方法带注解时，将注释放在注解上方。已有符合要求的中文注释时沿用，并在行为改变时同步更新。
- `backend` 是 Maven 父工程。`quotax-server` 按业务组织 Controller、Service、Mapper 和配置，依赖 `quotax-common` 与 `quotax-pojo`。
- 后端业务常量优先按用途封装到 `quotax-common` 的 `com.quotax.common`，例如接口路径、错误码、鉴权规则和业务校验规则。已有框架常量时直接复用。
- 前后端传输数据优先使用 `quotax-pojo` 中的独立类型。请求数据放在 `com.quotax.pojo.dto`，接口响应放在 `com.quotax.pojo.vo`，数据库映射类型放在 `com.quotax.pojo.entity`。Controller 和 Service 使用这些独立类型，避免在业务类内部声明数据类。
- `dto` 包内的数据类名以 `DTO` 结尾，`vo` 包内的数据类名以 `VO` 结尾。
