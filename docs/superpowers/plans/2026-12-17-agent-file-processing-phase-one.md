# 智慧大脑 · Agent 文件处理第一阶段执行计划

2026-12-17 制定，2026-12-18 更新 · 单机内部试用。设计输入为 `D:/download/智慧大脑-Agent文件处理第一阶段设计-V1.3-优化稿.md`（SHA-256 `E50747FB5E6425CB72EE31532FA21885C1251860D87B208FA33AD3A8280A89B2`）。下文节号引用该稿。本文不授权迁移、接入外部模型、发布或操作共享环境。

## 本地分阶段验收记录

实施分支 `codex/agent-file-processing-v1` 从 `cursor/Generative-UI-Engine` 的 `064dcbf` 切出。以下记录对应本地工作树。第 1 至 7 节保留开工时的设计、检查项与停止条件。可按[试用说明](../../../ag-ui/office-image/README.md)复验，默认关闭执行、下载和扩展格式。

| 阶段 | 已核对的结果 | 验收边界 |
|---|---|---|
| A · 归属与文件执行 | 独立 MySQL 8.0.45 上验证 V3 冲突时 V26 失败，冲突清除后唯一键生效。跨用户、跨 Agent 并发只有一方成功，同归属可重试。Docker 验证只读挂载、会话隔离、超时与撤权回收、四轮独立 JVM 重开和旧版下载 | 数据库用合成记录，四轮测试在每个进程重建 H2 登记。未迁移存量库 |
| B · 桌面与恢复 | Chrome 经测试后端及真实 Docker 完成 §5。两份同名原表只上传一次，刷新后继续三轮。独立重开四份成品，合计 360，占比 83.33% 和 16.67%，逆序后按部门合并为 3 笔和 2 笔，图表不含合计。再次下载首版 SHA-256 与原首版一致 | 脚本模型指定读取目标。深浅主题、窄屏、丢回执、重复提交和错误回执等浏览器用例含接口拦截 |
| C · 扩展格式 | 独立开关及容器用例覆盖 CSV 合并、DOCX 局部修改、文字 PDF 转 DOCX、TXT、MD 和仅下载 HTML。三份说明型 Skill 已核对目录结构 | PDF 混合页样本含无文字层空白页，未做 OCR。未导入、发布或绑定 Skill |

**12 月 18 日复验**　后端 33 个相关测试类共 116 项通过，跳过 0 项。四轮重开后使用 SDK 原生压缩，首轮原文退出近期上下文，脚本摘要保留 6 份文件引用。前端单测 128 项通过，构建通过，有大于 500 KB 的资源包提示。会话与文件浏览器回归 20 项通过，另有 1 项真实 Docker 四轮桌面联调通过。前一天 14 项浏览器回归与本次有重叠，不累计。测试结束后带 `chat.files` 标签的容器为 0。

### 12 月 18 日真实模型专项验收

按用户追加授权，使用项目配置的 deepseek-v4.1-flash-1017、独立 H2、真实 Docker、合成数据和临时 Java 测试入口。两组独立会话各六轮，只有第一轮附两份表。容器内在模型调用前监听 files/ 的 IN_ACCESS，按实际文件 ID 对照下表别名。下载后独立检查工作簿 XML。未接业务库或外部 MCP。结束时文件容器残留为 0。

首测第 2、4 轮虽然数字正确，却只读取原表。修改 FileTurnMiddleware 的版本选择与核验规则后，原指令复测如下。规则属于模型指引，不能保证每次稳定选对。

| 轮次 | 复测实际读取 | 下载核对 |
|---|---|---|
| 1 汇总 | F001、F002 | 300、60，合计 360，柱图排除合计 |
| 2 追加占比 | F003 | 数值 0.833333、0.166667，保留明细和图表 |
| 3 回到原表 | F001、F002 | 销售部 3、研发部 2，含负金额记录 |
| 4 合并 | F004、F005 | 两部门金额、占比与笔数正确 |
| 5 压缩后重算 | F001、F002 | 3 笔 330、2 笔 30，合计 360 |
| 6 给首版加标题 | F003 | 新增“部门业绩”，无占比列，明细保留，图表引用下移到第 3 至 4 行 |

复测第 4 轮 SDK 默认压缩自然触发，51 条变为摘要加 14 条近期消息。第 5 轮前测试入口在上下文副本追加 12 组合成普通对话，降低阈值调用原生压缩器和真实摘要模型，42 条变为 19 条。摘要含 6 个文件 ID，随后两轮模型输入已不含首轮原文。此项未验证压缩状态跨进程恢复。

前两次第 3 轮的“按研发部、销售部的逆序”存在歧义，结果与占比表同序。两份同名原表的展示编号也与提交顺序相反。两项均已在下述独立会话复验。

### 12 月 18 日同名编号和逆序关联复验

实施会话修复了 SDK 同优先级按 UUID 排序的问题。FileTurnMiddleware 依照提交的 attachment_ids 快照逐个设置引用优先级，并把附件编号、原名、ID、路径绑定在同一条引用中。后端相关测试 12 项、PC 6 项通过。独立复验重新编译了相关类，沿用上述真实模型与隔离环境，另开四轮会话，以下编号仅用于本次复验。

1. 选择 UUID 字典序与提交顺序相反的两份同名原件。提示只要求按编号统计，未提供预期值。模型输入的两条引用分别匹配提交 ID，容器实际读取两份原件。按 ID 重开原件、核对模型回答及下载表，第一份 3 笔 330 元，第二份 2 笔 30 元，包含负数 −20。
2. 第 2 轮交付金额占比表，销售部在前、研发部在后。第 3 轮交付笔数表，显式要求第一行研发部、第二行销售部。下载并断言行序相反后才提交第 4 轮。
3. 第 4 轮读取记录只包含第 2、3 轮成品。独立检查下载工作簿，研发部 60 元、16.67%、2 笔，销售部 300 元、83.33%、3 笔。按部门关联通过。结束时文件测试容器残留 0。本轮覆盖真实模型后端链路，PC 上传顺序另由浏览器回归覆盖。

**环境与待验项**　本机使用 Docker Desktop Linux 引擎 29.10.2，镜像 `chat-office@sha256:4c3cd404569e8ed250e673254b19ab1a993d44af30131b06c3f86e4b9fe5b5df`。真实模型审批，目标单机 Linux 的回退、并发和三组性能对比，以及目标库备份恢复和 V26 迁移均未验收。

### 12 月 18 日文件处理与 MCP、Langfuse 共存

根据本地试用需求，移除文件模式对外部 MCP 和 Langfuse 的启动互斥，保留 MCP 权限和审批。办公工具名提前保留，冲突的 MCP 工具使用独立注册名。完整追踪可能包含文件内容，脱敏留待后续处理。

本次装配、工具注册、追踪、审批、恢复和文件接口共 33 项回归通过。装配用例使用模拟 MCP 和不外发数据的追踪实现，未验收真实业务 MCP 与 Langfuse 平台收取记录。此批与前述测试存在重叠。V26 目标库迁移、前后端启动由用户负责，未据此认定目标环境已验收。

## 1. 交付顺序与开工条件

**先交付可从 API 重现的两轮 Excel。** 第一轮结束后销毁容器、重启 Java，先下载旧版，再零附件续问。必须同时拿到旧版可读、第二轮实际打开旧版、新旧内容与摘要正确三份证据。随后接默认桌面完成四轮和异常恢复，最后逐格式放开。全程一个 ChatSessions、一个共享 HarnessAgent，每会话独立只读目录。试用实例纯聊天也取沙箱，Docker 故障会阻断普通调用。

- **设计要求**沿用 §1–8 的隔离、事实来源、不可覆盖、恢复和验收语义。A/B 只开 XLSX。C 加 CSV、普通 DOCX、文字 PDF 转 DOCX、TXT、MD 和仅下载 HTML。排除 OCR、宏、加密、公式重算、复杂排版保真、文件中心、跨会话使用、共享下载、在线预览、多机和独立 Python 服务。
- **实施建议**包括下文新增类与脚本名、字段细节、错误码、参数、探针和测试名称。附件 §9 的模拟结果仅用于选择验证点。实际验证范围见文首记录。
- **待决**由相应负责人在首次依赖前记录选择。未解决时只推进无依赖的隔离测试，相关能力默认关闭。

| 决策人及最迟节点 | 建议与阻断条件 |
|---|---|
| 产品、前后端，A3 前 | 冻结 §3 接口、错误原因、重试提示。默认仅显示有效成品，已知期限才标过期。刷新后要保留失效占位需另外确认最小字段。正文冲突先维持 400，统一 409 需单独映射 SDK 异常 |
| 运维、安全，首个真实调用前 | 确认试用用户和工具策略、镜像摘要、模型可见数据、日志访问与留存、容量和时限、撤权触发源及处置人。无可信模型样本、无法限制传输或无法确认回收时禁止试用 |
| 后端，A2/A4a 各自验收前 | 用锁定版本实测获取前拦截、恢复失败转创建、工具前拦截和取消。任何路径不能可靠拒绝就停在替身阶段，评审 SDK 适配或版本调整后重跑，不用提示词兜底 |
| DBA、业务负责人，存量启用前 | 确认历史冲突归属、补登清单、备份恢复演练与写入窗口。无法确认的库不启用。独立空库不等待存量审批 |

### 制定计划时的代码基线

分支 `cursor/Generative-UI-Engine`，HEAD `92caf77`，与附件相同，`ag-ui/pom.xml` 锁定 2.1.0-BETA1。工作树已有目录、标题、日志、App、threadStore、submitMessage 等未提交变更和新增 threadCatalog.ts、ThreadListQueryTest、thread-catalog.spec.ts。开工先 `git status -sb`，核对相关 diff 和未跟踪测试，保留现有改动。下文后端相对 [Java 主包](../../../ag-ui/src/main/java/com/beyondzy/demo/)，前端相对 [src](../../../frontend/src/)，同名测试放各自测试树。每项先写失败用例，再实现并复跑。

| 已核对的入口与邻近用例 | 实施时要保住的行为 |
|---|---|
| config/chat/ChatConfiguration.sessions 传空日志参数，session/ChatSessions 构造 UserWorkspaceLog，254–336 行装配工具，344 行起恢复。UserWorkspaceSessionLogTest 覆盖用户工作区重开和同 ID 目录读取 | 保留日志与目录查询，分离工具文件系统。旧工作区测试不证明沙箱能复用同一 ID |
| session/SessionAccess.assertOwnedOrNew 允许未登记，mapper/session/AgentSessionMapper 按 Agent 查用户并 INSERT IGNORE。SessionAccessTest 明测未登记可用 | 分开新建、已登记和只读策略，避免一刀切破坏新对话。service/session/impl/AgentSessionServiceImpl 的侧栏隐藏记录也要查 |
| ChatSessions.submit 890 行起先 claim 再查 Inbox，命中即复制 metadata。turnSkillMetadata、turnUiMetadata 读取 latest()。CommandProjectionTest 覆盖续跑与拒绝 | 文件模式调整登记顺序，覆盖旧 metadata 前比较新输入。文件按本次 turnId 查原命令，不照搬 latest() |
| readmodel/threadStore.ts 以 thread 保存 sessionStorage、内存最多保留四个常规缓存项。submitMessage.ts 将 400/409 一律视为未接收，成功只取两个 ID。tests/threadStore.test.ts 已测技能重试、丢回执恢复、目录通知和旧页合并 | 继续用同步锁和权威消息替换。修正冲突、启动拒绝和迟到响应，覆盖缓存淘汰后恢复 |

## 2. A 阶段任务单

A0 后并行准备 A1 和 A3a。两者完成后，A2 接入归属与目录核验，A3b 接入命令。A2 → A4a → A4b 完成受限交付后，与 A3b 合流进入 A5 → A6。存量验证另行排期。

A2 用固定身份、合成文件和隔离容器验证挂载、恢复与清理。A4a 直接调用受限传输验证边界。A5 装配完成后，用脚本模型经真实提交入口重跑 A2 和 A4a，覆盖全部文件工具、Python 与交付。先验证同轮多步不重复注册、排队不提前发布、下一轮不沿用上轮引用，确认隔离与传输断言仍成立，再进入 A6。

### A0 · 后端和运维准备隔离夹具

- [ ] 在 config/chat/ChatConfiguration 及应用配置增加启动开关 `chat.files.enabled=false`、image、root，另设独立历史读取开关。分别准备全新 MySQL、chat.workspace、chat.files.root、`-Dagentscope.state.home`，后者还会追加 Agent ID。四者成套隔离，禁止不同登记库复用状态。核对路径真实位置、权限、同卷原子移动和 Windows 大小写。未配置时普通实例不探测 Docker。
- [ ] 建议固定 Python 3.12 Debian 镜像，预装 pandas、openpyxl、xlsxwriter、matplotlib、python-docx、pdfplumber、pypdf 和中文字体。检查 sh、GNU stat、grep、find、sed、tar、base64、python3，验证非 root 可写 work、outputs、绘图缓存。Docker Desktop WSL2 跑 Linux 容器，Windows JVM 分别测省略和传 working_directory，遇到 cd /d 用相对路径或适配 sh，禁止落到宿主执行。
- [ ] §7.4 建议初值为并发 1–2、每容器 1 核/2 GiB、禁网、无端口、限制 PID 和可写空间、移除多余能力，不挂 socket、凭据、业务目录。execute 默认 30 秒，另实现命令硬上限 60 秒、一次模型与工具执行预算 180 秒。应用验证实际生效值，SDK 未暴露的限制需客户端补齐。记录镜像摘要、运行限制和禁用模式回归结果。

### A1 · 后端和 DBA 收紧会话登记

- [ ] [脚本目录](../../../ag-ui/src/main/resources/db/mysql/) 当前最高 V25。核对目标版本后拟增 `V26__agent_session_unique_session_id.sql`，若被占用顺延并更新交付清单。新库按前置条件升序执行适用的 V2–V25，核实 V3 的联合唯一键，再单独加 `UNIQUE KEY uk_agent_session_id (session_id)`，保留旧键。启动时文件模式检查真实约束，不能以 SchemaRunner 或建表成功放行。
- [ ] 存量先在隔离 MySQL 用 V3 重现不同用户或 Agent 可登记同 ID。按实际排序规则执行 `SELECT session_id, COUNT(*) FROM agent_session GROUP BY session_id HAVING COUNT(*) > 1`，另逐字节比对大小写、逐用户日志键与登记、隐藏记录、孤儿及跨 Agent 冲突。先备份，人工核实后按审核清单补登，再冻结所有写入者、复核差异为零、执行新增脚本。用 SHOW CREATE TABLE、SHOW INDEX 和双连接抢占、旧日志重开验证。失败停写核对实际 DDL，禁止自动合并、改名、覆盖日志。目标库另批，记录版本、脚本校验和、顺序、执行结果和约束。
- [ ] 修改 AgentSessionMapper、service/session/AgentSessionService 与 impl、SessionAccess。按 session_id 单独查完整三元组，拒绝多行。登记后无论影响行数均精确比对 sessionId、userId、agentId，再查隐藏和权限。无服务、身份异常、记录缺失、读失败均不得执行。所有向已迁移库写入的入口都要回查，包括关闭加工后的旧调用者。先部署兼容回查再切唯一键。
- [ ] 新会话允许合法 PC/H5 UUID v4、AG-UI 的 thread 加无连字符 UUID。核对 agui/impl/AguiServiceImpl 自带 ID 和历史合法 ID，按现有校验兼容，拒绝路径片段。未登记只能暂存或发起首次提交，不能借日志探测他人会话。先读新对话返回空态或不可见，不登记。验收同归属并发幂等、异归属仅一方成功、忽略插入后错配不启动。

### A2 · 后端打通首次绑定和每次调用检查

- [ ] ChatSessions.session、startStored、storedContext 和无 userLog 的启动分支共用已验权上下文工厂。恢复使用日志对应用户，先核验再 upgradeApproval 和 agent.session(context).start()。检查 task、latestTask 相关 tasks()、interactionViews、HitlService 的 answer/choose/cancel、重写和 AG-UI。查询优先查日志或投影，必须取句柄时用同一绑定，禁止读触发升级、登记或启动。拒绝项跳过并记原因，不能阻塞无关会话。
- [ ] 新增 config/chat/OfficeSandboxFactory。共享默认和每会话新建独立 DockerFilesystemSpec，显式 SESSION、workspaceProjectionEnabled(false)、NoopSnapshotSpec、根 /workspace、network none。仅会话配置用 WorkspaceSpec + BindMountEntry 绑定稳定 files 目录到 /workspace/files，只读，首次取句柄前写入 RuntimeContext 的 SandboxContext。缓存首次上下文后不能动态改绑。SDK 键 sandbox/session/{sessionId} 不含用户和 Agent。
- [ ] 拟用 SandboxExecutionGuard.tryEnter 在获取前复核资格、残留、目录与失效文件，协调 A3a。共享默认 spec.client 注入受控 SandboxClient。create/resume 均检查真实容器 ID、镜像、限制及全部挂载源、目标、bind、RW=false。恢复安全失败锁住本次获取，连带阻断 fallback create。不能只靠可能吞异常的 beforeStartCallback 或较晚的 onAgent。
- [ ] 推理和每个工具调用前核对本次 SandboxAcquireResult 未释放且与实际身份、容器一致。缺失即拒绝，禁止使用共享代理上的其他绑定。完成、取消、超时、崩溃重启后以实例标签和容器 ID 核实进程、容器回收，不能只看 SDK 返回。根、镜像或限制变更先排空旧绑定。证据覆盖先查状态再提交、双用户和同用户双会话同名异内容并发、B 活跃时 A 丢绑定、旧容器错挂、Docker 断开及残留。文件工具和 Python 均不能改正式文件或看见另一会话、暂存、元数据、日志和状态根。

### A3a · 后端建立唯一文件服务

- [ ] 新增 service/chat/ChatFileService、impl/LocalChatFiles、web/chat/ChatFileController。按 §3 提供暂存、列表、下载，内部提供 validateBatch、publishInputs、deliver、reconcile、cleanup。仅服务端解析 root/<user>/<session>/，以 Agent 归属复核。staging/ 放未发布原件和临时写入，metadata/<fileId>.json 记录归属、ID、安全展示名、来源、格式、字节、SHA-256、创建/到期和发布轮次，files/<fileId>.<ext> 仅放正式文件。无文件表、依赖图或命令镜像。
- [ ] 流式计量并限制 multipart 解码、临时盘和取消清理。分别设输入、输出白名单，验证实际结构、扩展名、普通文件、规范路径和链接，限制 ZIP 展开量和条目，不抽全文或预制摘要。建议每轮 5 份、每份 10 MiB、合计 20 MiB，成品每份 10 MiB。用户级并发预留数量与容量，三类文件均计入，磁盘下限和解压阈值由 A0 确认。超限拒绝新增，历史引用不消耗显式附件额度。
- [ ] 会话级互斥协调发布、清理与执行准入。先在挂载外完成整批校验、落临时记录，再同卷逐件原子移入，不覆盖、不替换目录。校验实体与最终 JSON，容器实读整批后才放行。故障注入每次移动前后与回执前，重启先封闭入口核对原命令、摘要、记录。首份完整则保留，仅原轮可继续时补齐其余。孤件、缺件或摘要不符不展示，不明实体移出挂载，隔离无把握则暂停。完整成品丢回执先查旧记录。禁止凭实体补造成功。
- [ ] 用可控时钟实现 §4.4。建议未发送及启动前拒绝从上传起 24h，排队及正式原件从上传起 7d，成品自各版首次保存起 7d。排队解除按原时钟，拒绝不重置。普通到期拒绝新访问，在途授权调用可结束，空闲后下次获取前移出。清理需查 Inbox，未知占用先保留并阻断不安全使用。hideThread 在运行、待审批和重写时拒绝，隐藏后阻断访问与恢复，按原期清理。紧急撤权立即停读写、取消并核实回收再隔离，无法确认则封闭会话。

### A3b · 后端接入命令和恢复

- [ ] web/chat/req/SubmitTurnRequest 增尾字段 List<String> attachment_ids，保留原 3–7 参数构造器。ChatController.submit 透传，ChatSessions.submit 原重载委托新签名。保留非空正文、重写锁、selected_skill、ui_version、ui_channel、ui_submission、html_ui_version。无附件不写新 metadata，旧日志缺字段按空处理。
- [ ] 登录、校验 ID 和当前执行权后按 A1 分流。已登记可见才查当前归属 Inbox，按 request_id 命中原始 submit 时**先比较本次有序 ID**，相同才复用原 Skill、UI、附件快照并交本次正文给 SDK 完整比较。已移走暂存也可返回原状态。不同种类命令键冲突拒绝。测试增删、替换、换序、改正文和技能更新后同键重试。
- [ ] 新请求先校验整批暂存归属、有效期、格式、额度和占用，再完成首次登记回查。保留现有冻结逻辑，仅追加 `chat_files_v1={"attachment_ids":["F001","F002"]}`。在既有同步提交段内让占用检查、Inbox 接收与清理互斥，按命令和文件记录判断，不另建幂等表。统一锁顺序，避免持有文件锁等待模型或回调。并发两个新键抢一份暂存只能一个接收。新会话并发登记回查后复核原键。
- [ ] 用下表驱动重启、审批、取消及注入故障测试。request_id 对应初始 commandId，turnId 由 SDK 派生。respond/resume 可换命令与 runId。每次限定用户、Agent、会话和原 turnId。

| 已核实事实 | 动作与断言 |
|---|---|
| 仅上传 | 目录无新会话，运行容器不可见。移除只解除草稿引用 |
| Inbox accepted，无 started/rejected | 保持排队且不可见，重启由 AgentSession.start 按原条件调度。执行复查 7d，过期明确失败、零模型调用 |
| Inbox rejected 且无 SessionLog inbox/started | 返回原拒绝，重启不跑。用户主动新键才可复用有效、未发布、无占用暂存。超时或 Docker 报错不能推定拒绝 |
| 已 started，待审批或中断 | 核实执行、工具结果与权限，原生允许才 respond/resume。即使下一轮排队仍找原 submit，重验并重注册。临时输出丢失提示可用版本，重算由用户决定 |
| 完成、失败、取消或回执未知 | 留存已发布原件与已交付版本，回答中断也可下载。先查原操作，禁止重发外部操作。仅模型宣称完成时无下载项 |

### A4a · 运行时先证明传输有界

- [ ] 新增 config/chat/BoundedSandboxClient 与受限 SandboxFileTransfer。原生 ArtifactDeliveryTool 在 target 前下载，附件指出默认 docker cp 临时落盘再 readAllBytes。故 create、resume 都要替换传输实现，拒绝时显式失败，禁止 supportsFileTransfer=false 触发命令回退。实测 wrapper 保留生命周期和原生文件工具能力。
- [ ] 交付前检查本次调用、权限、绑定和 force。只收 outputs/ 下单层普通文件，分别验证真实源和另给下载名，拒绝绝对路径、穿越、目录、链接、特殊类型。建议 docker cp 标准输出解析 tar，限制总字节、头开销、耗时，只认匹配名称的单个普通条目。核对声明与实读、结束标志、退出码，防预检后替换。内容最多读上限加 1 字节判超，立即中止进程、关闭流并清临时文件。不能先完整复制再检查。
- [ ] 两分支各跑合法 10 MiB、+1 字节、预检后增长或换链接、多条目、异常路径、截断、超时和非零退出。保留内容与归档计数、调用分支、清理和 target 调用次数。失败无回退、无发布。若原生工具不能在下载前检查参数，先加受控工具入口并验证唯一注册，未通过不开放交付。

### A4b · 后端完成版本交付

- [ ] 新增 service/chat/impl/LocalArtifactDeliveryTarget，复核用户、Agent、会话、轮次、配额、实际内容和格式。以同一份有界字节算摘要并委托 A3a。按归属、轮次、规范化名互斥。相同摘要复用 ID 和原期限，失效不复活。不同摘要返回 fail 提示换名，禁止 conflict 引导覆盖，force=true 一律拒绝。跨轮同名也生成新 ID。测试并发重试与保存后断线。
- [ ] 实体、记录复读通过才返回。短源名，自定义回执开头放 `F003 · files/F003.xlsx · 部门汇总.xlsx` 和用途。模型后续按正式相对路径定位，页面仅查文件服务。

### A5 · 运行时接通原生上下文与权限

- [ ] ChatSessions 构建分支互斥。普通模式保留 disableShellTool、disableFilesystemTools、原 abstractFilesystem 与 8/16 次迭代。文件模式用 filesystem(A2)、artifactDeliveryTarget(A4b)、ToolkitConfig.parallel(false)、建议 maxIters(16)。两者保留 sessionLogStore(store)、原审批、Skill、UI 链。禁默认工作区技能、宿主投影、工作区上下文、@ 路径展开、记忆工具与钩子、Web、子 Agent、动态工具配置。
- [ ] 新增 config/chat/FileTurnMiddleware。instruction 仅固定规则，文件内容视为数据。onAgent 用 SessionRecorder.TURN_ID_KEY 精确找原 submit，经 A3a 发布。WorkspaceContextMaterials.register 注册每份 ContextItem，来源 chat-file:<id>、revision 用核验摘要、REFERENCE、required=true，内容仅 ID、安全名和正式相对路径。同源替换保留其他来源。缺本次绑定、缺件或必需材料超预算明确停止。不改原文，不放二进制，无附件轮不自动注入清单但同会话有效文件可读。
- [ ] config/skill/SkillTurnMiddleware 保留可见性、版本冻结、显选和发现，仅绑定审核后的纯说明 spreadsheet Skill，不挂宿主缓存。逐一测 list_files、glob_files、grep_files、read_file、write_file、edit_file。execute 在容器用 Python 查看表头、样本、类型、缺失和公式，计算后重开核对再 deliver_artifact。测脚本报错修正、同批串行和跨会话并发。保留 MCP 审批与执行前复查，内置工具按批准策略放行，拒绝重名、策略缺失、权限变化和无绑定，试用不连真实写业务 MCP。

### A6 · 联调负责人验收两轮 API

- [ ] A5 通过后先执行本文 §4 的出口检查。通过真实 agent.session(context).submit、Docker 与模型跑本文 §5 前两轮。对照附件 A1–A6 分别归档登记、并发隔离、回收、上下文、有界传输和两轮证据，任一失败停止扩大试用。

## 3. 联调契约（建议冻结稿）

相对 `/api/sessions/{id}`。AuthRequests 取得服务端身份，WebFlux 阻塞 I/O 移至阻塞调度器，跨线程显式传已核验身份。任何请求均不接受宿主路径。

| 接口 | 输入、响应与约束 |
|---|---|
| POST /files | multipart 单字段 file，返回 `{file_id,name,size}`。同名不同服务端 ID，仅暂存 |
| POST /turns | JSON `{"request_id":"r_101","message":"按部门汇总","attachment_ids":["F001","F002"]}`。保留全部旧字段和原 Task 回执 commandId、turnId、status 等。空数组同省略，重复 ID 拒绝，不排序。第二轮换键省略附件 |
| GET /files | `[{file_id,turn_id,name,size,expires_at}]`，仅当前可下载成品。size 字节，时间带时区 ISO 8601，可一轮多件 |
| GET /files/{fileId} | 每次重验身份、可见性、读取权限、来源、实体、摘要和期限，校验与发送保持同一版本。Content-Disposition attachment 加安全文件名，X-Content-Type-Options nosniff，Cache-Control private, no-store。禁止静态映射和公开 URL |

建议 400 参数、格式或正文冲突，404 统一不可见，409 占用或附件冲突，413 超限。给出稳定原因如 ATTACHMENT_MISMATCH，联调覆盖网关响应。区分确定拒绝、原命令冲突、启动拒绝和传输未知。列表与下载不依赖 Docker。反测原件、暂存、跨用户、跨 Agent、跨会话、未登记、隐藏、撤权、过期和篡改。

## 4. 出口检查与 B 阶段桌面任务

- [ ] **出口检查，A5 后、真实试用前，B/C 再回归。** 后端检查 readmodel/ThreadViewAssembler、ToolResultResolver、UserMessageOrigin、web/readmodel/ReadModelController、ChatController 快照与 SSE、AguiServiceImpl、审批展示、service/chat/impl/AnswerActionServiceImpl、ChatShareServiceImpl。用合成标记逐出口查工具卡、长块及原始结果、审批、重写输入输出、分享快照和旧快照重放。工具卡只留动作、状态、短结果，审批留必要信息。禁止内部脚本、抽样、内部文件名与路径、附件元数据或下载授权泄漏。分享只保留允许的可见内容。模型只用获准样本，限制抽样及工具输出。检查宿主模型、外部追踪和本地 SessionRecorder，关追踪仍须管本地日志。指标无正文或完整命令输出。
- [ ] **B1，A6 后。** web/chat/OpenUiCapabilitiesController 在 /api/chat/ui-capabilities 增可选 files.uploadEnabled、downloadEnabled。components/openui/capabilities.ts 独立解析，缺失或失败隐藏。main.tsx、App.tsx 仅默认窗口化 PC 向 components/chat/ChatComposer.tsx 传控件，显式排除 H5、LegacyChatApp 和 AG-UI，保持表单原提交。沿用 auth/api 登录与过期处理，若 apiFetch 无上传进度则加同鉴权 XHR 适配。按本地选择键保序，显示同名序号、大小、逐件进度、移除、失败重试和会话复用提示。未完或失败未处理禁止发送，删除后迟到成功不回填。测取消无空会话、第六份、总量、压缩损坏、磁盘不足以及六份历史仍可用。
- [ ] **B2，依赖 B1。** readmodel/threadStore.ts 的 Submission 固定选取顺序的 ID 副本，beginSubmission 同步加锁后才清草稿。submitMessage.ts 只序列化快照，retrySubmission 复用键、正文、技能、UI 和 ID。账号隔离内存及 sessionStorage，旧无附件结构兼容，归属不明不跨账号恢复。切会话仅清未发送草稿，保留原会话待确认项。按账号、会话、requestId 和加载代次过滤迟到结果，避免覆盖 active-thread、目录或新用户缓存。退出调用 clearThreadStores 并释放下载对象 URL。
- [ ] **B3，依赖 B2。** 提交回执读 Task.status 和 Task.error，状态流读 CommandProjection.Command 的 status 和 reason。两路按同一 commandId 核对，迟到的排队回执不能覆盖已确认的终态。HTTP 200 且 status 为 rejected 时显示启动拒绝，不能只凭两个 ID 展示执行成功。超时、回执残缺保持 uncertain 锁，先查状态流和原命令，必要时原快照重试，不换键、不重传。输入冲突展示原请求核对入口，明确启动拒绝解释原因并允许用户主动新建。测试双击、乱序上传、状态早于 HTTP、刷新、切换超过四个会话、退出再登录、审批后下一轮排队及 §2 恢复表全部分支。
- [ ] **B3 首次发送丢回执。** 现有 submitMessage.ts 收到回执才保存 active-thread，components/ThreadListPanel.tsx 刷新时靠该键恢复。建议在首次发送前随 Submission 保存按账号隔离的待确认会话和请求 ID，仅选择或上传不写。刷新时按当前账号恢复，保留用户后来主动切换的选择，提供返回待确认会话的入口。先查命令，未查到不能推断未接收。收口后清除对应待确认标记，退出时清理。覆盖服务端接收后断线和请求未到达两支，刷新后均能定位原请求。必要时原键重试，最终只有一次接收、一次发布，无重复气泡。再测旧账号迟到回执不能切换新账号的会话。
- [ ] **B4，依赖 B1 和 A4b。** 新增 readmodel/chatFiles.ts，WindowedTranscript.tsx 按用户、会话、turn_id 对应 turnId，每轮单一挂点，按 file_id 去重。同轮多件、回答中断没有完整助手消息时也提供轮次挂点。进入、轮次结束、重连、已知到期刷新清单，下载走 apiFetch。窗口外关联保留至分页加载。列表失败只重查，过期禁用，撤权清缓存。CommandProjection 仅保留未完成和最近 64 条已收口命令，测 65 轮后旧版仍在、投影重建不重放。沿用 rm_*、display_*，不写文件权利到展示层。
- [ ] **B5，B3+B4 后。** PC 深浅主题、宽窄屏跑 §5 四轮、失败和长对话。确认用户原文气泡只出现一次，参考材料、审批答复和压缩摘要不增加用户气泡。用 §8.1 B1–B6 对照草稿、幂等、恢复、审批、失效展示、召回逐组签收。

## 5. 可重复验收样本

两份均为 `部门明细.xlsx`，列为部门、金额。F001 三行销售部 100、销售部 150、研发部 80，小计 330。F002 两行销售部 50、研发部 −20，小计 30。下表 ID 是别名，记录服务端实际映射。独立校验程序从鉴权下载文件重开，用 openpyxl 和工作簿 XML 核对单元格、数字格式及图表系列，不以模型回答或公式缓存代替结果。

| 轮次及指令 | 实际打开 | 独立断言 |
|---|---|---|
| 1 两份表按部门汇总，给我带柱状图的 Excel | F001、F002 | F003 共 5 笔，销售部 300、研发部 60、合计 360。柱图类别和值均仅引用两部门，排除合计 |
| 2 给刚才的报告加一列占比 | F003 | F004 保留汇总和图表，数值为 300/360、60/360，显示 83.33%、16.67%。原件与 F003 摘要不变，F003 无占比，两轮分别可下载 |
| 3 回到最初两份表，统计每个部门有几条记录 | F001、F002 | F005 销售部 3、研发部 2，负数计数。加测要求与 F004 部门逆序 |
| 4 把占比和记录数合成一张表 | F004、F005 | F006 按部门关联，销售部 300、83.33%、3，研发部 60、16.67%、2，逆序也正确 |

A 用 API，B 从桌面重做。首轮保存三份摘要、容器与挂载证据，回收后重启 Java，B 另刷新页面，先下载 F003 再同会话新键无附件发第二轮，确认新容器。后三轮均不重新上传。建议在隔离测试进程记录实际成功打开的正式文件 ID、读字节与轮次，包括 Python 子进程，区分发布探测与业务读取。只有列表、脚本文本、回执、模型自述或正确总数均不足以证明打开，缺可信轨迹标未通过。

**长对话闸门。** A5 显式 flushBeforeCompact(false)，保持原生 Compaction。四轮后插入普通对话，核实未追加清单、真实压缩事件、首轮原文离开近期上下文、无压缩前记忆提取。重开后逐题保留定位依据与实际打开 ID。

1. “用最初的两张表重算合计”要读 F001、F002 得 360。“在第一版没有占比列的报告上加标题”要读 F003 另存，不允许从 F004/F006 倒推。
2. 摘要缺 ID 仍可区分时查回执、目录、小样本或授权历史，不能直接要求重传。不可区分时列候选澄清，核实过期才提示重传，不替换版本。只问数字可不生成文件。
3. 默认 ARTIFACTS 摘要先跑，工具结果前 500 字符保留短引用。通过即停。若漏关键 ID，调整 summaryPrompt 保留 {messages} 再复测。仍失败才评审 SessionViews.transcript() 加原 Inbox 的本会话按需查询，固定当前身份、不接受外部会话 ID。不开整组记忆工具，不预建索引。

## 6. C 阶段及交付验证

- [ ] B 通过后逐项扩展 A3a 双白名单、镜像和审核 Skill，每种单独开关或按发布批次放开。spreadsheet 测单表统计绘图及 CSV 合并核对行数与合计。document 测 DOCX 仅指定段落变化，表格和其他段落保留。pdf 逐页判文字层，PDF 转 DOCX 对照文本和页码，扫描或混合页明确未提取范围。TXT、MD 重开核对中文与换行。HTML 仅输出附件，不进入 HtmlArtifactServiceImpl 预览，回归原 HTML UI 开关与 OpenUI。损坏、宏、加密拒绝并说明。
- [ ] 单机 Linux 复跑 A2、A4a、A4b、两轮重启、取消回收和撤权。固定样本、模型、并发与镜像，对比普通模式、文件模式纯聊天、Excel 的首响应、内存峰值、冷启动、上下文开销、模型轮次、总耗时、传输字节、召回命中、错误类别和残留。超预算不扩大范围。

### 测试命令和证据

按 [README 验证](../../../README.md#验证) 在隔离配置运行。先按[试用说明](../../../ag-ui/office-image/README.md)配置镜像摘要和专用目录，MySQL 迁移用例按该文档在独立空库单独运行。缺条件跳过须单列，禁止连接默认共享资源。

```powershell
# 从仓库根开始
Set-Location .\ag-ui
mvn -B -ntp "-Dtest=SessionAccessTest,UserWorkspaceSessionLogTest,ThreadCatalogTest,CommandProjectionTest,UserMessageOriginTest,ChatShareTest,HtmlUiTurnTest,ProjectionServiceTest" test
mvn -B -ntp "-Dtest=ChatFileSettingsTest,FileSessionRegistrationTest,ChatFileFormatsTest,LocalChatFilesTest,ChatFileControllerTest,FileTurnRecoveryTest,OfficeExitTest,OfficeToolExposureTest,OfficeDockerTest,OfficeExcelIntegrationTest" test
mvn -B -ntp test
mvn test-compile dependency:build-classpath "-Dmdep.outputFile=target/test-classpath.txt" "-DincludeScope=test"
Set-Location ..\frontend
node --import ./tests/resolve-ts.mjs --experimental-strip-types --test tests/threadStore.test.ts tests/chatFiles.test.ts
npm test
npm run build
# 先确认 18087、15173 空闲或确属隔离服务
npm run test:e2e -- tests/e2e/chat-files-pc.spec.ts tests/e2e/chat-files-recovery.spec.ts tests/e2e/submission.spec.ts tests/e2e/thread-catalog.spec.ts
# 另需 18089、15179 空闲及 OFFICE_TEST_IMAGE
node node_modules/@playwright/test/cli.js test --config playwright.office.config.ts
npm run test:e2e
Set-Location ..
git diff --check
```

前端 tests/chatFiles.test.ts 测归组、过期、乱序与隔离，tests/e2e/chat-files-pc.spec.ts 和 chat-files-recovery.spec.ts 测入口与恢复。tests/office/office.spec.ts 使用独立后端和真实容器。拦截接口须标明，另用获准真实实例执行 §5。脚本模型、内存日志、H2、模拟容器各自只能证明对应逻辑。

建议按 `verification/agent-files/<批次>/` 交付脱敏报告。每项记录代码版本与工作树范围、开关和环境、命令、通过/失败/跳过数、预期与实测、证据路径及未决项。按替身、隔离 MySQL、真实 Docker、真实模型、桌面、目标 Linux、存量迁移和回退分栏。合成样本关联匿名用户/Agent/会话、request/command/turn/run、事件顺序、文件别名与摘要、容器标识、挂载只读、实际读取量、重开校验和回收结果。不得附凭据、原始用户数据、完整脚本、原始日志或下载链接。实施时同步 README 的开关、手动迁移及验证说明。

## 7. 回退演练与停止条件

1. **功能回退**先关闭新上传与加工准入，冻结自动恢复。按全实例 Inbox、SessionLog 清点排队、待审批、中断、在途和结果未知任务，包含无附件但依赖历史文件的轮次。核实原结果，按原生能力等待或取消并收口，无法确定的会话阻止启动。核实容器和后台进程已退出。
2. 关闭执行并重启回原工具装配，保留原用户日志、全局唯一约束和归属回查。保持授权历史列表与下载，断开 Docker 验证旧版摘要、权限、期限仍正确，普通聊天可用、新附件被拒、未决任务未偷偷续跑。前端缺能力字段时隐藏操作。不得直接回滚到忽略登记冲突的代码。
3. **越权、错挂、传输失控或隔离异常**立即停止受影响执行及读取，取消并核实回收，隔离相关文件，无法限定影响范围时暂停整个实例。保留日志、文件、索引及状态供核对，不自动删除。修复后重跑归属、双会话隔离、传输、撤权与恢复失败用例，重新核对授权才能恢复。
