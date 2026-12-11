# CLAUDE.md

本文档为 Claude Code (claude.ai/code) 提供在本仓库中工作时的参考指引。

## 项目概述

`manager-api` 是 `xiaozhi-esp32-server` 生态系统的 Java Spring Boot 管理后台。它为 `manager-web`（Vue.js 管理控制台，端口 8001）和 `manager-mobile`（uni-app）前端提供 RESTful API，同时也是 `xiaozhi-server`（Python AI 核心，端口 8000）的配置数据来源。本服务运行在 **端口 8002**，上下文路径为 `/xiaozhi`。

## 技术栈

- Java 21，Spring Boot 3.4.3
- Maven 3.8+（无 wrapper，直接使用系统 `mvn`）
- MyBatis-Plus 3.5.5 + MySQL 8.0+
- Apache Shiro 2.0.2（Jakarta classifier）负责认证
- Druid 连接池
- Redis 5.0+（缓存、会话数据）
- Liquibase 管理数据库迁移
- Knife4j 4.6.0 / SpringDoc OpenAPI 生成接口文档

## 常用命令

```bash
# 编译
mvn compile

# 打包（默认跳过测试，由 surefire 插件配置决定）
mvn package

# 运行应用（需要 MySQL、Redis；读取 application-dev.yml）
mvn spring-boot:run

# 运行全部测试（覆盖 skipTests）
mvn test -DskipTests=false

# 运行单个测试类
mvn test -Dtest=DeviceTest -DskipTests=false

# 运行单个测试方法
mvn test -Dtest=DeviceTest#testWriteDeviceInfo -DskipTests=false
```

服务启动后，接口文档地址：`http://localhost:8002/xiaozhi/doc.html`

## 架构

### 包结构

```
xiaozhi
├── AdminApplication.java          # 入口类
├── common                         # 共享基础设施
│   ├── annotation                 # @LogOperation、@DataFilter
│   ├── aspect                     # Redis 缓存切面
│   ├── config                     # MybatisPlus、Swagger、Async、RestTemplate
│   ├── entity/BaseEntity.java     # id、creator、createDate
│   ├── exception/ErrorCode.java   # 集中式 5 位错误码
│   ├── redis/RedisUtils.java      # Redis 操作封装
│   ├── service/{Base,Crud}Service.java
│   ├── utils/Result.java          # 标准接口信封：{code, msg, data}
│   └── xss/                       # XSS 过滤与 SQL 注入过滤
└── modules                        # 业务模块
    ├── agent                      # 智能体、聊天记录、声纹、MCP
    ├── config                     # 向 xiaozhi-server 暴露的运行时配置
    ├── device                     # ESP32 设备注册、OTA
    ├── knowledge                  # RAG 知识库（RAGFlow 适配器）
    ├── llm                        # LLM 服务集成
    ├── model                      # 模型供应商与配置管理
    ├── security                   # Shiro 配置、OAuth2 过滤器、密码工具
    ├── sms                        # 阿里云短信
    ├── sys                        # 用户、参数、字典、服务端管理
    ├── timbre                     # TTS 音色
    └── voiceclone                 # 声音克隆（火山引擎）
```

### 模块内部结构

每个模块通常遵循：
- `controller/` — REST 端点，返回 `Result<T>`
- `service/` — 业务逻辑接口 + 实现
- `dao/` — MyBatis-Plus Mapper（通常继承 `BaseMapper` 的接口）
- `entity/` — 数据库实体，继承 `BaseEntity`
- `dto/` — 请求/传输对象
- `vo/` — 响应视图对象
- `mapper/*.xml` — 自定义 SQL，位于 `src/main/resources/mapper/`

### 认证模型

`ShiroConfig` 中配置了两套独立的认证过滤器：

1. **用户 OAuth2 过滤器**（`oauth2`）— 校验 admin/web 用户的 Bearer Token。默认应用到所有路径（`/**`）。
2. **服务密钥过滤器**（`server`）— 校验预共享的服务密钥，用于 `xiaozhi-server` 的机对机调用。应用到 `/config/**`、`/agent/chat-history/report`、`/agent/chat-summary/**`、`/agent/chat-title/**`。

公开（匿名）端点包括登录、注册、验证码、OTA、doc.html，以及少量播放/下载 URL。

### 数据库与迁移

- **Liquibase** 驱动 schema 变更。主变更日志位于 `src/main/resources/db/changelog/db.changelog-master.yaml`。每个 changeset 引用一个带日期的 SQL 文件。修改表时，**新增 changeset + SQL 文件**；不要编辑已有 changeset——编辑已应用的 changeset 会改校验和，启动报 `Validation Failed: ... was: ... but is now ...`。本地开发库若已因此损坏，恢复方法：`UPDATE DATABASECHANGELOG SET MD5SUM=NULL;` 让 Liquibase 下次启动重算校验和。
- **MyBatis-Plus** 配置：`id-type: ASSIGN_ID`，`map-underscore-to-camel-case: true`。实体扫描包：`xiaozhi.modules.*.entity`。Mapper XML 位置：`classpath*:/mapper/**/*.xml`。

#### 开发环境数据库

本地开发使用 **RDS MySQL（AliSQL 内核，与阿里云 RDS 同源）**，通过 Docker 容器 `powermem-rds-test` 运行，通过 MySQL 协议连接。进行业务测试需要直连数据库时，使用以下连接信息（与 `application-dev.yml` 一致）：

| 项 | 值 |
|---|---|
| 地址 | `127.0.0.1`（可用 `DB_HOST` 环境变量覆盖） |
| 端口 | `13306`（可用 `DB_PORT` 环境变量覆盖） |
| 用户名 | `root` |
| 密码 | `rds_test_pw` |
| 数据库 | `egg_database` |
| 容器 | `powermem-rds-test`（`songhuaxiong/alisql:8.0.44-3`） |

JDBC URL：`jdbc:mysql://127.0.0.1:13306/egg_database?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&nullCatalogMeansCurrent=true&useSSL=false&allowPublicKeyRetrieval=true`

库数据由 OceanBase 容器 `seekdb`（端口 `2881`，root/`123456`）迁移而来，迁移脚本与注意事项见 `/tmp/egg-migrate/README.md`。

**Liquibase 记账表大小写**：AliSQL 的 `lower_case_table_names=0`，Liquibase 4.20 只认大写表名 `DATABASECHANGELOG` / `DATABASECHANGELOGLOCK`。从 OceanBase 导入的库其记账表是小写，必须改名，否则 Liquibase 会把库当成全新的、从头重跑全部 changeset 并中途失败：

```sql
RENAME TABLE egg_database.databasechangelog    TO egg_database.DATABASECHANGELOG,
             egg_database.databasechangeloglock TO egg_database.DATABASECHANGELOGLOCK;
```

命令行连接：本机未装 mysql 客户端，用仓库脚本（密码从 `application-dev.yml` 读取，勿在命令行 inline 密码）：
`main/xiaozhi-server/venv/bin/python scripts/db-query.py "SHOW TABLES"`（仅只读语句）

> 注意：该脚本从 `application-dev.yml` 读连接参数，因此现在查的是 AliSQL（13306）。要查原 OceanBase 库需显式改用 `2881` 的连接信息。

### 配置模式

系统参数保存在 `sys_params` 表中，并缓存到 Redis。`SysParamsService` 提供 `getValue(String paramCode, Boolean fromCache)` 和 `getValueObject(String paramCode, Class<T> clazz)` 用于类型化读取。`ConfigService` 将这些参数聚合成结构化配置载荷，供 `xiaozhi-server` 消费。

### 宠物领养

手机号绑定是破壳后的账号级门槛，用于后续手机号登录。邀请码和 NFC 领取、孵化、破壳接口允许未绑定用户体验；任一未删除宠物已破壳且微信账号未绑定手机号时，后续业务接口统一返回 `WECHAT_PHONE_REQUIRED`（10228）。绑定、账号及宠物状态恢复接口保持可达。普通非微信账号及管理员维持原有权限。

小程序获取 OTA 聊天凭据时按数据库设备类型与归属检查手机号，不信任客户端上报的 board。聊天服务和设备私有配置入口保持原有行为，不增加手机号判断。绑定成功后沿用既有设备和破壳成果；本次未新增手机号登录或账号合并。

领养名额、渠道互斥与建蛋集中在 pet 侧的领养 module。NFC 领取编排只处理资产、领取记录和安全门禁，通过一次领养调用完成邀请码宠物替换与 NFC 建蛋，继续加入同一事务；邀请码领养沿用各自名额与核销规则。并发领养按用户串行化，并保留宠物唯一索引兜底。

NFC 资格查询和已有宠物返回仅读取存储快照，不刷新今日心情、不调用 LLM；主页与详情仍按需刷新。资格查询失败应进入既有错误与重试流程，不得降级为“可领取”。测试需覆盖心情缺失、跨渠道并发、重放以及任一步失败整体回滚，数据库行为使用隔离 MySQL 验证。

### 错误码

所有错误码集中在 `xiaozhi.common.exception.ErrorCode`。格式：5 位数字，前 2 位标识模块，后 3 位标识具体错误。错误消息通过 i18n 解析（`i18n/messages*.properties`）。

### 基础模式

- 所有实体继承 `BaseEntity`（字段：`id`、`creator`、`createDate`）。
- 所有接口响应使用 `Result<T>`，`code = 0` 表示成功。
- 校验分组：`AddGroup`、`UpdateGroup`、`DefaultGroup`。
- 实体/DTO/VO 中广泛使用 Lombok `@Data`。

## 开发约定

### 测试规则

- **定向测试优先**：修复后先跑 `mvn test -Dtest=TargetTest` 验证，再跑全量确认无回归，避免重复跑。
- **测试数据隔离**：测试不得硬编码真实业务数据（如游戏类型 `DRAW_TOGETHER`）。使用专用测试字典项或 mock，避免撞真实 dev DB 唯一键。

### 定时任务大数据处理铁律

**业务定时任务需要大量处理数据时，必须采用批量/分页方式，禁止一次性全表查询加载到内存。**

- 使用 MyBatis-Plus `Page` 分页查询，默认单页大小不超过 500 条
- 单条记录处理失败必须捕获异常，不得影响同页其他记录
- 优先在数据库层完成批量更新；确需在应用层更新时，逐条处理并配合分页
- 日志必须记录总处理数、成功数、失败数，便于排查

反例：`List<Entity> all = dao.selectList(null)` 一次性加载全表。

## 用户角色与权限

### 角色体系

`sys_user` 表通过 `super_admin` + `role` 两个字段控制权限：

| super_admin | role | 身份 | 可见菜单 |
|-------------|------|------|---------|
| 0 | - | 普通用户 | 首页、设备管理 |
| 1 | admin | 管理员 | 全部菜单 |
| 1 | operator | 运营者 | 仅"内容运营"菜单 |

### 后端权限

- 接口级权限仍统一使用 `@RequiresPermissions("sys:role:superAdmin")`，不区分 admin/operator。`Oauth2Realm` 仅按 `superAdmin` 注入 `sys:role:superAdmin` / `sys:role:normal`。
- `role` 字段仅用于前端菜单可见性控制（`manager-web` 的 `HeaderBar.vue`）。
- 用户信息通过 `GET /user/info`（`LoginController`）返回 `UserDetail`，包含 `superAdmin` 和 `role` 字段。

### 创建超管/运营者

- 系统第一个注册用户自动成为超管：`SysUserServiceImpl.save()` 在 `getUserCount() == 0` 时置 `super_admin=1`；`role` 取库表默认值 `admin`。
- 后续用户需手动 SQL 提权：

  ```sql
  UPDATE sys_user SET super_admin = 1, role = 'admin' WHERE username = 'xxx';
  UPDATE sys_user SET super_admin = 1, role = 'operator' WHERE username = 'xxx';
  ```

### 扩展指引

- 新增角色：在 `role` 字段增加新值（如 `viewer`），前端 `HeaderBar` 添加对应 `v-if` 条件。
- 后端角色鉴权：如需服务端区分 admin/operator，可在 `Oauth2Realm` 中按 `role` 值注入不同权限标识。
- 用户管理 UI 提权：如需在智控台直接设置角色，在用户管理页增加角色选择器，后端增加 `PUT /admin/user/role` 接口。
