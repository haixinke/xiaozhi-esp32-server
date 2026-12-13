# CLAUDE.md

后端服务的全局规范统一维护在本文件中，适用于 Claude Code、Codex 等工具。新增或修改规范时只更新本文件，`AGENTS.md` 仅保留指向本文件的指引。同时遵循[仓库根目录指引](../../AGENTS.md)。

## 本地开发

`manager-api` 是 Spring Boot 后端，为管理端和蛋宝宝小程序提供业务接口，并向聊天服务 `xiaozhi-server` 下发配置。启动入口为 [AdminApplication](src/main/java/xiaozhi/AdminApplication.java)。

在 `main/manager-api/` 下使用 JDK 21 和系统 Maven。先用 `mvn -v` 确认 Maven 实际使用的 JDK。依赖版本和构建插件见 [pom.xml](pom.xml)。

| 操作 | 命令 |
| --- | --- |
| 编译 | `mvn compile` |
| 启动服务 | `mvn spring-boot:run` |
| 定向测试 | `mvn -DskipTests=false -Dtest=WechatPhoneGateTest test` |
| 全量测试 | `mvn -DskipTests=false test` |
| 运行测试并检查 NFC 覆盖率 | `mvn -DskipTests=false verify` |
| 打包（默认跳过测试） | `mvn package` |

[application.yml](src/main/resources/application.yml) 默认启用 `dev`，本地服务地址为 `http://localhost:8002/xiaozhi`，开发环境接口文档位于 [doc.html](http://localhost:8002/xiaozhi/doc.html)。下文接口路径省略 `/xiaozhi`。

启动前核对 [开发配置](src/main/resources/application-dev.yml) 中的 MySQL 和 Redis。开发库默认指向 `127.0.0.1:13306/egg_database`，可用 `DB_HOST`、`DB_PORT` 和 `REDIS_HOST` 覆盖相应设置。不要把密码、令牌或真实用户数据写入文档、命令行和测试样例。

## 代码导航

- 业务代码位于 [modules](src/main/java/xiaozhi/modules/)。从对应模块的 `controller/` 跟进 `service/impl/` 和 `dao/`，自定义 SQL 位于 [mapper](src/main/resources/mapper/)。沿用模块现有的 DTO、VO 和校验分组。
- 常规 JSON 接口使用 [Result<T>](src/main/java/xiaozhi/common/utils/Result.java)，`code = 0` 表示成功。业务错误码维护在 [ErrorCode](src/main/java/xiaozhi/common/exception/ErrorCode.java)，消息同步更新 [i18n](src/main/resources/i18n/) 下的 `messages*.properties`。
- 聊天服务通过 [ConfigController](src/main/java/xiaozhi/modules/config/controller/ConfigController.java) 的 `POST /config/server-base` 获取公共配置，通过 `POST /config/agent-models` 获取设备私有配置。排查配置差异时检查 [ConfigServiceImpl](src/main/java/xiaozhi/modules/config/service/impl/ConfigServiceImpl.java) 的组装逻辑、`sys_params` 参数和 Redis 缓存。

## 认证与权限

[ShiroConfig](src/main/java/xiaozhi/modules/security/config/ShiroConfig.java) 按顺序匹配路径。匿名入口使用 `anon`，`/config/**` 等服务间接口使用 `server` 校验服务密钥，其余路径默认使用 `oauth2` 校验用户 Bearer Token。新增路径时核对具体规则和末尾的 `/**` 兜底规则，补充 [ShiroConfigTest](src/test/java/xiaozhi/modules/security/config/ShiroConfigTest.java)。

`GET /user/info` 返回 `superAdmin` 和 `role`。[Oauth2Realm](src/main/java/xiaozhi/modules/security/oauth2/Oauth2Realm.java) 根据 `superAdmin` 授权。普通用户获得 `sys:role:normal`，超管额外获得 `sys:role:superAdmin`。该权限检查不区分 `admin` 与 `operator`，前端菜单可见性不能代替后端授权。`SysUserServiceImpl.save()` 在用户表为空时将首个用户设为超管。

## 蛋宝宝业务约束

### 免费领养与 NFC 领取

- `POST /pet/adopt` 由 [PetServiceImpl](src/main/java/xiaozhi/modules/pet/service/impl/PetServiceImpl.java) 随机选择原型。仅无活跃宠物的用户可领取免费蛋。旧请求字段 `inviteCode` 不参与核销或孵化加速。
- [PetAdoptionModule](src/main/java/xiaozhi/modules/pet/service/impl/PetAdoptionModule.java) 统一管理名额、渠道互斥和建蛋。免费领养与 NFC 领取按用户串行化，并保留数据库唯一索引。正式 NFC 领取按用户、编号序列、宠物行的顺序加锁。
- [PdcNfcClaimServiceImpl](src/main/java/xiaozhi/modules/pdc/nfc/service/impl/PdcNfcClaimServiceImpl.java) 负责资产校验和领取记录，通过 `claimNfcEgg()` 完成领养。NFC 可替换 `FREE` 和历史 `INVITE_CODE` 来源的宠物。同原型已被不可替换来源占用时拒绝领取。取号、替换、建蛋和领取记录必须在同一事务中回滚或提交。
- NFC 资格查询和返回已有宠物时只读存储快照，不刷新今日心情、不调用 LLM。查询失败必须进入错误与重试流程，不能判为可领取。测试覆盖心情缺失、跨渠道并发、请求重放和失败回滚，数据库行为用隔离的 MySQL 验证。

### 破壳后绑定手机号

[WechatPhoneGate](src/main/java/xiaozhi/modules/wechat/service/WechatPhoneGate.java) 按账号的持久化状态判断。存在微信映射、所有映射均未绑定手机号且任一未删除宠物已破壳时，受限业务接口返回 `WECHAT_PHONE_REQUIRED`（10228）。

[WechatPhoneInterceptor](src/main/java/xiaozhi/modules/wechat/interceptor/WechatPhoneInterceptor.java) 按 HTTP 方法和路径放行登录、绑定、状态恢复、领养及孵化等操作。普通非微信账号和超管保持原有访问权限。小程序获取 OTA 聊天凭据时，按数据库中的设备类型与归属校验，不信任客户端上报的 `board`。聊天服务和设备私有配置入口不额外增加手机号判断。

## 数据库迁移与批处理

- Liquibase 迁移入口为 [db.changelog-master.yaml](src/main/resources/db/changelog/db.changelog-master.yaml)。变更表结构或初始化数据时，新增带唯一 ID 的 changeSet 和对应 SQL 文件。不要修改已应用的 changeSet 或其 SQL。校验和不一致时先核对版本历史、目标库和迁移记录。
- 大批量定时任务优先使用数据库批量更新。需要逐条处理时使用 MyBatis-Plus `Page` 分页，默认每页不超过 500 条，禁止一次加载全表。隔离单条异常，记录处理总数、成功数和失败数。

## 测试与验证

- Maven 默认跳过测试，运行测试时显式指定 `-DskipTests=false`。先运行受影响的测试类，再做全量回归。单方法示例为 `mvn -DskipTests=false -Dtest='WechatPhoneGateTest#anyBoundMappingReleasesBindingRequirement' test`。
- 部分集成测试直接使用 `dev` 配置，运行前确认 MySQL 和 Redis 指向隔离环境。使用专用测试数据或 mock，避免与真实业务字典、账号和唯一键冲突。
- 继承 [MySqlContainerSupport](src/test/java/xiaozhi/modules/pdc/nfc/support/MySqlContainerSupport.java) 的 NFC 测试使用 `nfc-test` 和 Testcontainers，需要可用的 Docker 环境。
- [CI](../../.github/workflows/test.yml) 在全量测试后运行 `bash scripts/check-integration-tests.sh`，检查指定集成测试的 Surefire 报告。复核时使用本次构建生成的报告。
