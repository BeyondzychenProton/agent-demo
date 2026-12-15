# 海卓大脑 · AgentScope 学习与联调项目

> 当前实现入口，更新于 2026-12-01。架构与验证边界见 [当前架构说明](docs/superpowers/specs/2026-11-30-current-architecture.md)。早期文档中的无鉴权、本地展示存储、演示工具和旧包路径属于历史版本。

项目采用 React + CopilotKit、Spring Boot WebFlux、AgentScope Harness、MyBatis-Plus 和 MySQL。保持单体部署；模型及满天星 MCP 是外部服务。

## 当前主链路

```text
前端输入 → POST /api/sessions/{id}/turns → ChatSessions → HarnessAgent → 模型 / MCP
                                                            ↓
                                                     SessionLog + Inbox
                                                            ↓
                                                     ProjectionService
                                                            ↓
                                                      MySQL rm_* 表
                                                            ↓
前端窗口化展示 ← /api/v2/threads/{id}/view + /events（SSE，按游标续读）
```

CopilotKit 保留输入组件和线程目录；默认消息展示使用 v2 读模型，不通过 connect 重放完整历史。旧 AG-UI、完整快照和增量接口继续提供兼容能力。

## 数据职责和部署边界

| 数据 | 保存位置 | 职责 |
|---|---|---|
| SessionLog、Inbox | `chat.workspace/<userId>/.agentscope-runtime/` | 执行、命令和审批事实，框架负责恢复 |
| `agent_session`、`agent_session_object` | MySQL | 会话归属与自定义标题 |
| `display_*`、`rm_*` | MySQL | 可从日志重建的展示索引、版本、分页和长内容块 |
| 用户、登录会话、通讯录、Skill、MCP、权限与管理记录 | MySQL | 应用业务配置和状态，不能作为展示缓存删除 |

会话目录默认标题、时间和排序从 SessionLog 与 Inbox 派生；`ThreadCatalog` 是代码中的派生器，不代表存在 `thread_catalog` 表。

用户气泡按提交来源识别。`UserMessageOrigin` 在同一会话中按顺序读取执行日志，用 `inbox/started` 的 `submit`、`input/received` 和 `input/applied` 关联框架冻结的消息 ID。审批答复、恢复时重复的输入、框架合成消息及上下文压缩摘要不生成新用户气泡。旧日志尚无命令边界的历史段和迁移基线保留普通用户消息，通过框架标记排除内部内容，不匹配正文关键词。

完整快照在一次日志扫描中生成聊天正文、卡片和输入来源状态。旧版 SSE 从快照末尾接续时复用该状态，从更早游标接续时按该位置恢复。V2 增量展示使用独立检查点，缓存同时核对索引代次与两份日志的水位。

升级后首次访问会按会话重建旧版展示索引。部署前确保原工作区挂载完整，执行和 Inbox 日志可读。水位回退、日志断档或重建事务失败时保留原索引，恢复原日志后重试。旧分页和订阅游标失效后重新加载。无需手工清表或修改表结构。既有分享是独立冻结快照，不会随投影重建更新，若曾分享含内部摘要的会话，需单独核查并停止或重新分享。

首轮完整回答完成后，后台使用首条用户问题生成一次会话标题，原样采用 DeepSeek Harness 的首消息标题提示词（中文约 10 字、英文约 5 词，单行纯文本），见 `ag-ui/src/main/resources/prompts/thread-title.txt`，来源与许可见同目录 `thread-title.NOTICE`。自动名称复用按用户隔离的 `agent_session_object`，不覆盖手动改名；失败保留首条消息标题。v2 SSE 的 `thread-title` 事件携带单条名称及版本，前端局部更新侧栏和页头，不重新加载整个列表或改变排序。无需新增数据库迁移。

主聊天区域不显示独立的“正在执行”状态条；分析与工具过程仍在原有过程分组中展示，分页加载及运行状态判断继续沿用原契约。

当前审批接收协调使用进程内锁，运行日志位于本机工作区。MySQL 展示持久化不等于已经支持多实例执行；扩展部署前需统一设计日志共享、执行协调和审批并发。

## 已实现能力

- 登录、Cookie/Bearer 会话、首次登录改密、当前用户隔离与管理端鉴权。
- 提交幂等命令、排队状态、流式回复、分页历史、断线续读和长正文分块。
- MCP 工具启动发现、服务和工具启停、连接验证、目录与管理记录；新增或变化的定义需重启加载。
- 写工具执行前人工审批，支持批准、拒绝和等待阶段取消；外部结果不明时不自动重试写操作。
- Skill ZIP 解析、草稿与发布版本、Agent 固定版本引用、归档恢复和变更记录。
- 内容可见范围、部门规则与个人 INHERIT/GRANT/DENY 授权；工具调用时复查当前有效权限。

管理端的总览、独立审计日志页、系统设置等仍含演示占位内容，具体状态以对应源码和功能说明为准。

## 源码阅读顺序

1. `ag-ui/src/main/java/com/beyondzy/demo/config/chat/ChatConfiguration.java`：模型、MCP、技能仓库及运行装配。
2. `session/ChatSessions.java`：日志读取、命令提交、归属校验和兼容视图。读取日志只准备身份；归属登记在提交时完成。
3. `config/skill/SkillTurnMiddleware.java`：每次执行开始时计算技能可见性和内容快照，避免把首次打开会话时的配置固定给后续任务。
4. `session/HitlService.java`：联合执行日志和 Inbox 恢复交互、接收决定、等待阶段取消。
5. `readmodel/ProjectionService.java`、`ReadModelStore.java`：增量投影、检查点、游标、分页和内容块。
6. `service/readmodel/impl/ReadModelPersistenceServiceImpl.java`：展示条目、变更和水位的事务提交。
7. `frontend/src/readmodel/threadStore.ts`：订阅复用、版本合并、历史窗口和提交结果核对。
8. `frontend/src/components/permissions/`：个人权限、部门授权、撤销、历史抽屉及快照加载。

后端维持 `config / contract / domain / enums / mapper / service / exception / handler / web` 分层，聊天运行、协议适配和投影位于 `session / agui / readmodel / display`。HTTP 请求 DTO 放在 `web.<feature>.req`；权限业务输入在 `service.permission.PermissionCommands`，共享输出在 `contract.permission.PermissionView` 和 `service.skill.view.SkillPackageView`。

## 环境与启动

- JDK 21、Maven、Node.js 与 npm。
- MySQL 表结构按仓库的 `ag-ui/src/main/resources/db/mysql/V*.sql` 核对并手动迁移；迁移脚本存在不表示当前数据库已应用。应用不自动创建业务表。
- 聊天改版新增 `V20__chat_answer_actions.sql`，保存回答版本与赞踩反馈；上线前在目标库核对并应用。重写只改变展示，后续对话仍使用原会话记录，不重新执行工具。附件与语音未接入。
- 配置 `spring.datasource.*`、`chat.api-key`、`chat.base-url`、`chat.model`、`chat.workspace`；本地凭证放入未跟踪的本地配置或环境变量。
- 使用 MCP 时配置 `mcp.endpoint`、`mcp.app-key`、`mcp.secret` 和 `mcp.discovery-phone`。发现手机号仅用于目录发现，实际业务调用使用当前登录用户身份。

后端：

```powershell
cd D:\qwenWork\agentscope-learn-demo\ag-ui
mvn -DskipTests package
java -jar target/ag-ui-1.0-SNAPSHOT.jar
```

前端：

```powershell
cd D:\qwenWork\agentscope-learn-demo\frontend
npm ci
npm run dev
```

实际端口和代理以本地配置为准。默认后端 8087，前端开发地址通常为 `http://localhost:5173`。

OpenUI 默认对所有已登录用户开放 PC 和 H5 的生成、渲染及交互，生成模式为 `on-demand`。`chat.openui.rollout-user-ids=*` 表示全部已登录用户，指定逗号分隔的用户 ID 可收窄范围，显式空值关闭用户范围。原有 `generation-enabled`、`render-enabled`、`interaction-enabled`、`pc-enabled`、`h5-enabled` 和 `generation-mode` 配置仍可覆盖默认值；外部配置优先，修改后需重启后端。OpenUI 不授予业务工具、数据或审批权限。已有发布材料中的关闭配置仍是可用的显式覆盖，不代表当前代码默认值。

平台共享触发规则：需要补齐两个及以上适合表单收集的结构化条件时，优先使用 OpenUI；按需模式先加载目录，再生成表单，无需用户点名 OpenUI。普通问答、单个简单缺项、用户明确要求纯文字及原有 choice/HITL 流程按原方式处理。目录或受支持的表单不可用时回退 Markdown。当前目录修订为 r4，r1–r3 保留原文与摘要供历史恢复；更新提示后运行 `npm run openui:prompt` 生成后端资源，重启后端后对新轮次生效。

`chat.projection-poll-millis` 可通过环境变量 `CHAT_PROJECTION_POLL_MILLIS` 覆盖，范围 50–1000ms，默认 100ms。后台投影与 v2 SSE 使用相同间隔；同会话订阅共享初始化和短期状态查询，每个 SSE 连接保留自己的续读游标。

## 验证

```powershell
# 后端：模型、MCP 均使用测试替身；核心展示测试使用独立 H2 + 真实 Mapper/JDBC 事务
cd D:\qwenWork\agentscope-learn-demo\ag-ui
mvn test

# 前端类型检查、构建与单元测试
cd ..\frontend
npm run build
npm test
```

原生 MySQL 的权限、MCP 和通讯录集成测试仅在提供对应 `PERMISSION_TEST_MYSQL_*`、`MCP_TEST_MYSQL_*`、`DIRECTORY_TEST_MYSQL_*` 隔离库变量时运行。H2 回归不能替代 MySQL 的方言、并发和迁移验收；报告需单独列出跳过数量。

浏览器测试前准备独立脚本模型服务的类路径：

```powershell
cd D:\qwenWork\agentscope-learn-demo\ag-ui
mvn test-compile dependency:build-classpath -Dmdep.outputFile=target/test-classpath.txt -DincludeScope=test
cd ..\frontend
npm run test:e2e
```

Playwright 配置启动临时日志、独立 H2 和脚本模型服务。测试身份只在 `src/test` 的独立服务中配置。权限管理浏览器用例拦截管理接口，验证页面交互和提交契约；生产权限事务由后端测试与原生 MySQL 集成验收覆盖。

## 文档

- [当前架构、六项改进与验收边界](docs/superpowers/specs/2026-11-30-current-architecture.md)
- `docs/superpowers/specs/`：对应日期的功能决策和验收记录，不能单凭旧文档推断当前实现。
- `docs/learning/`、`docs/integration/`：学习与对接资料；部分早期内容保留旧接口和路径，使用前与当前源码核对。


会话分享新增 `V21__chat_share.sql`（含中文表/字段注释），需按现有手动迁移流程应用。分享链接允许免登录只读查看；创建、更新和停止仍需登录。部署时将 `/share/` 转发到应用后端，使用接收方可访问的域名；本机 `localhost` 链接只能用于本地验证。分享快照不自动追加后续消息；更新轮换链接，停止或从目录删除会话后原链接失效。

登录页使用手机号、密码和图形验证码，不提供二维码入口。上线前须手动执行 `ag-ui/src/main/resources/db/mysql/V22__login_captcha_remember.sql`（先确认 V5 已应用，V22 的 ALTER 仅执行一次），再同步更新前后端。当前代码中的 V5 建表启动器不会升级已有表，也不会自动执行 V22；未迁移的数据库不能直接运行新版登录链路。

`GET /api/auth/captcha` 返回编号、PNG 图片和 120 秒有效期；刷新可传 `previousId` 撤销旧码。`POST /api/auth/login` 新增必填 `captchaId`、`captchaCode` 和可选 `rememberMe`（默认 false）。验证码错误、过期、已消费或缺失均拒绝登录，每次尝试消费一次，密码错误也需刷新；答案仅保存摘要，验证码存储支持多实例共享。旧的手机号密码调用方需同时适配验证码。

“记住我”勾选后使用持久 Cookie，绝对有效期沿用 `chat.auth.absolute-ttl=7d`；不勾选使用会话 Cookie，服务端最长 `chat.auth.session-ttl=8h`。续写 Cookie 不延长绝对过期时间，也不把会话 Cookie 转成持久 Cookie。浏览器的会话恢复设置可能恢复会话 Cookie，服务端 8 小时上限仍有效。前端不保存密码；退出成功撤销服务端会话并清除当前对话选择，失败则保留页面并提示重试。

侧栏账户区仅保留齿轮按钮：菜单提供“切换深色模式／切换浅色模式”和“退出登录”，管理员额外显示“管理界面”。主题偏好保存到当前浏览器，刷新及退出后的登录页继续使用所选主题；切换不重置当前会话或输入草稿。深色样式覆盖 PC 聊天、过程详情、技能列表、账户和会话菜单、确认弹窗及分享提示，管理端和 H5 保持各自配色。分享成功显示顶部居中的“对话链接已复制”轻提示，3 秒自动消失。


## Generative UI Engine V1 实施状态

HTML能力独立于OpenUI：`chat.html-ui.generation-enabled/render-enabled/pc-enabled/h5-enabled`默认全部false，`rollout-user-ids`默认空，`policy-revision`标识当前策略。生产客户端准入尚未认可，即使打开配置也不能生成或读取HTML。generation与`langfuse.enabled=true`互斥，配置变更需要重启。

产物是用户工作区内不可变JSON，不提供静态HTML映射。关闭generation停止新产物；关闭render拒绝正文读取，客户端在能力刷新（30秒/focus）后卸载。已有交付内容不能追回。回退必须保留HTML工具参数的安全出口过滤，不能回到泄露历史参数的版本。不自动清理产物/日志/数据库，保留期限仍需确认。

隔离开发与测试结果、Gate 2缺口和Gate 3拒绝状态见[实施验收](verification/generative-ui-v1/implementation/functional-acceptance.md)。当前未部署、未开启生产HTML。
