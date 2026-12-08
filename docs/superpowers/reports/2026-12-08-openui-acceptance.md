# OpenUI P0/P1 本地验收与 P2 审批材料

> 后续缺陷复核：ac5f11b及原C0/C1存在草稿泄漏和并发预算两项缺陷，历史通过不能覆盖。当前修复、回归和新制品身份以[缺陷修复复核报告](2026-12-08-openui-defect-recheck.md)为准。以下225/82/74、模型和性能均为原阶段历史证据，不表示本次全部重跑；原4aa6503前端包不含修复。

日期：2026-12-08，Windows 11，Asia/Shanghai。仓库 `BeyondzychenProton/agent-demo`，工作分支 `cursor/Generative-UI-Engine`。以[实施方案](../plans/2026-12-08-smart-brain-openui-implementation.md) §6.2、10–13.2和用户本轮开工授权为准；用户明确不要求Linux双平台。

## 交付结论与构建

P0安全底座与P1完整按需执行/真实恢复已完成本地实施和技术验收。生产按需默认关闭，P2仍未获批；此报告不是上线许可。没有推送、部署、扩大灰度、真实OA操作、业务库变更、依赖升级或新增业务表。

| 阶段 | 本地提交 | 内容 |
| --- | --- | --- |
| P0.1 | `0f6d564` | 生成资产LF范围规范与跨CRLF比较修复；纳入原未跟踪的实施文档 |
| P0.2 | `247dfd3` | 原正文/完整变体/流式目的与结果资格；可读复制/分享 |
| P0.3 | `b8854c6` | 官方运行时前固定最小准入、组件/动作/字段/草稿/结果限额 |
| P0.4 / C0 | `171bff0` | 表达策略、PC/H5能力协商、内部目录Web摘要隔离和旧派生缓存重建 |
| P1.1 | `e5343ec` | 固定格式/目录的内部ToolBase、请求视图压缩、一次补载和恢复路径 |
| P1.2恢复候选 | `776523d39ed6446bae727643896fafa4771ed966` | 真实持久化/关闭实例/恢复、原生压缩、隔离MySQL、兼容目录及评测工具 |
| C1最终来源修复 | `4aa650305e9deded0895adda6a1408b55ef3d852` | 请求副本补最多4组调用ID/name提示；真实来源和权限校验不变 |

交付目录：`C:/Users/shanH/.codex/tmp/openui-delivery-20261208/`。C0与C1各自的`app.jar`、`frontend.zip`及最后的`identity.json`固定源码、锁文件、资产和制品SHA256。C1 JAR `DB5E6C8751D20F4EF9192AAFE6B5866A09EF8A950E33A059346FADFD05173553`，ZIP `3405BC6AEB9053EC5AB048FCDA3766EAF4FDE27736059333BD3D1C27D9260C41`。C0 JAR `A39CAA1D99231FB306D8839D0B0246702CE2CE65878A2417BDF3D49F8F60DBCA`，ZIP `A0AD6F82D6FFCF9E5A303F83A9BC651539C2F9AB37A6F8E050E8DD2EF0909557`。制品含仓库既有本地构建配置，只在本地保存；生产制品仍须按现有秘密配置管理流程重新准备，不能公开分发该本地包。

C1默认：generation/render/interaction/PC/H5关闭、用户集合空、generation-mode=inline、policyRevision=disabled；未修改应用配置。仅测试服务显式启用isolated策略。当前r3 SHA256 `0b488c4c3c6e975d339412f6172567482a7683e580c3979db959c7a22a4109ef`；r1 `24c794590afeed65a164bea1b9f9a382e635c7e264678798600405f63037ac77`、r2 `4c7f04ef03f6f0dd385c880ce8baecfe918b45b5a41a0960b03718450543de24` 均保留。r2/r3仅改提示与示例，组件schema/安全语法/历史含义不变。

## 自动化与证据

- 前端 `npm test`：82/82；`npm run openui:check`、TypeScript与生产构建通过。日志`frontend/openui-p12-{unit-final,check-final,build}.log`（最终构建另见c1-build）。
- 后端 `mvn -o -q test`：全套224例，首次221通过、3例因缺显式MySQL环境跳过；随后以3个全新本机隔离库补跑`McpMySqlIntegrationTest,DirectoryMySqlIntegrationTest,PermissionMySqlIntegrationTest`，3/3通过。随后新增真实来源提示Harness用例，关键组37例中36例直接通过，1个SDK合并SYSTEM的测试假设修正后目录5/5复验。最终225个不同用例通过、0失败/错误/剩余跳过。`junit-final.json`和Surefire逐类报告可复核，不将历史测试数冒充本轮。
- P1关键组37例覆盖目录/Policy/旧版本/Skill装配/来源/Skill撤权与恢复；其中`OpenUiCatalogRecoveryTest`10/10。真实模型样本与原生恢复用途分开，不用脚本模型证明真实模型质量。
- 浏览器回归：独立后端、`reuseExistingServer:false`，无业务配置/OA；main OpenUI套件45例，approval套件59/59（包含重复安全回归）。另有新PC/H5按需链路2例、PC/H5真实模型逐条回放2例、生产前端资产性能1例、真实模型ToolResult来源回放1例。重复用例不重复累计，总计74个不同浏览器用例通过（含后续新增首文本/资源2例）。
- 早期失败已定位并复验：生成资产CRLF、旧Mockito缺approvalDisplay stub、SSE测试错误序列化包装对象、React capture覆盖value tracker、H5测试错误套用桌面placeholder/Enter，以及并行Playwright争用报告目录。测试工具新增类型错误已修正并重新编译。没有为通过测试删日志、放宽安全边界或改业务审批。

复现入口（在对应目录执行）：

```powershell
# frontend
npm run openui:check
npm test
npm run build
npx playwright test --config playwright.openui.config.ts
npx playwright test --config playwright.approval.config.ts
npx playwright test --config playwright.openui-catalog.config.ts
npx playwright test --config playwright.openui-latency.config.ts
# ag-ui
mvn -o -q test
```

评测/性能/恢复的原始命令、固定输入和工具分别在 `frontend/scripts/evaluate-openui-model.py`、`validate-openui-evaluation.mjs`、`OpenUiEvaluationProjection`、`OpenUiHarnessBenchmark`、`OpenUiMysqlRecovery`及对应Playwright测试。真实模型脚本只在内存读取现有模型配置，不输出凭证；输出必须指向受控本地目录。评测前需生成`ag-ui/target/openui-model-projection.json`，使用evaluation配置（含实际生产构建preview）；完整步骤见交付目录README。不要并行重用同一Playwright输出目录。

## T01–T15覆盖与边界

| ID | 本轮证据入口 | 结论 |
| --- | --- | --- |
| T01 | OpenUiTurnTest、OpenUiCatalogTest、真实模型ordinary20及关render网络测试 | 普通无loader/全文、静态例子不激活、0额外业务请求 |
| T02 | openui-shared/openui-meeting E2E、会议fixture、三类结果模型来源样本 | 会议/采购/工单及原choice/审批通过 |
| T03 | openui-meeting流式身份、openui-shared非最终读取、openuiDisplay单测 | 流式inert/最终错误清空/过程和中断不取结果 |
| T04 | ReadModelStoreTest、openui-shared PC/H5投影、模型60×2回放 | 4095/4096/4097与完整变体分支；正文0/60截断 |
| T05 | openuiPolicy/openuiShared单测、安全E2E | 最小语法/派生增长/输入/URL/XSS/pattern预算拒绝，未写求值/类型/资源证明框架；500组件预算程序的100次更新/长任务/堆观测已补测，保留冷启动51ms记录 |
| T06 | 流式/离屏草稿、SSE重连/翻页与账号缓存单测和E2E | 原状态/版本与请求隔离，取消旧读取 |
| T07 | ToolResultResolverTest、来源E2E、OpenUiPolicyTest与旧MeetingResult | 本地/远程/跨轮/跨用户/内部结果拒绝 |
| T08 | 同源去重/2并发4来源/业务错误/非法path E2E | 原状态保留、结果限额提示，不调用MCP补结果 |
| T09 | ChatShareTest/SharedPageSecurityTest/ChatInteractionDesignTest、复制/分享/重写E2E、旧缓存重建 | 所选全文可读复制；匿名无runtime/动作；全部内部Web副本仅摘要 |
| T10 | 提交与同requestId回执不确定/冻结重试E2E、原后端幂等测试 | 复用原锁与原请求，0重复受理 |
| T11 | openuiMeeting/openuiShared/threadStore单测、草稿/退出账号切换E2E | 敏感值仅内存、TTL/配额/存储异常不破坏回执 |
| T12 | SkillApprovalVersionTest10、ChatSessionsSkillWiringTest、目录并发/冲突测试 | 显式Skill/撤权/原审批、内部非MCP且无审批 |
| T13 | OpenUiPolicyTest、8组合+冻结重试E2E、PC/H5按需闭环 | 表达开关正交；0新ACL，原鉴权/工具权限不绕过 |
| T14 | OpenUiCatalogRecoveryTest10、OpenUiMysqlRecovery2、跨进程8 JVM/4组、C1身份 | 原生压缩/有限补载、缺失/hash、旧r1/兼容revision、真实挂起重启并保留日志 |
| T15 | 此报告token/模型/性能、audit、24迁移、3个MySQL测试与回滚材料 | 本地证据已交付；依赖/生产SLO/数据治理/生产灰度门禁仍未放行 |

## 模型、token与4 KiB

固定部署模型名 `deepseek-v4.1-flash-1017`，temperature=0、max_tokens=6000、非流式请求、最大并发3，无业务工具/OA。固定60条：普通20、适宜UI20（四类各5）、显式Skill提示10、目录不可用10；代表场景有重复采样，覆盖不代表真实业务分布。Skill评测是选定Skill说明的合成输入，真实SelectedChatSkill/版本/撤权由JUnit验证。恢复故障集为受控模型协议回执，真正重启由后面的Harness证据证明。

r1首轮因2200输出上限出现未闭合；r2复测仍有尾部字符串拼接等拒绝项；r3在不扩大语法的前提下明确参数与示例。首轮r1/r3各有一次网络失败，分别保留原记录并单独重试；r3最终60/60有回答。全套最终样本未主动修补模型输出或挑选成功子集。适宜UI19/20（门槛18/20），另1条自主Markdown；普通20/20无loader。失败集10/10Markdown，0业务重复执行。

以下是每个端各自重放全部60条的同一结果；`合法/尝试`与`实际展示/合法`分母不同。4KiB投影来自真实Java ReadModel，不是浏览器模拟截断。`details.text`标记出现即禁止激活UI。

| 分类 | 回答数 | 字节范围（UTF-8） | UI尝试 | 合法/尝试 | 截断/合法 | PC实际展示/合法 | H5实际展示/合法 |
| --- | ---: | --- | ---: | --- | --- | --- | --- |
| 会议 | 5 | 1007–1401 | 5 | 5/5 | 0/5 | 5/5 | 5/5 |
| 采购测算 | 5 | 986–1279 | 5 | 5/5 | 0/5 | 5/5 | 5/5 |
| 工单 | 5 | 763–1214 | 4 | 4/4 | 0/4 | 4/4 | 4/4 |
| 只读计划 | 5 | 678–937 | 5 | 5/5 | 0/5 | 5/5 | 5/5 |
| 显式Skill提示 | 10 | 695–1505 | 7 | 7/7 | 0/7 | 7/7 | 7/7 |
| 普通问答 | 20 | 394–1400 | 0 | 不适用 | 不适用 | 0次UI | 0次UI |
| 目录不可用 | 10 | 439–1567 | 0 | 不适用 | 不适用 | 0次UI | 0次UI |

整体截断0/60；各端26/26合法UI实际显示。合法率达到100%不意味着所有回答都强制UI。保留原4096-byte/1024-codepoint预览限制；P0另测4095/4096/4097，最后一条截断后UI/结果读取均0。当前无同类反复截断，不触发有界完整正文专项。

额外真实模型来源场景：普通“展示受控结果”3条中2条Markdown、1条复制成计划Table，0条ToolResult（保留该观察）；明确用户意图为“只读界面并保留来源引用”后，3/3自主loader、3/3生成合法ToolResult，但初轮将toolName当callId，实际来源读取0/3失败；保留失败证据。已修复为在加载目录后的请求副本中补最多4组上下文调用ID/name短提示，不含业务正文、不改结果或资格校验。同意图复测3/3正确opaque callId、540–578 bytes。结果为受控工具合成数据；源ID/顺序/轮次经过实际ToolResultResolver校验再送PC/H5回放。此定向成功不覆盖掉普通请求的选择差异。

Provider实际usage探针（同输入，不按字节估token）：base=40、bootstrap+schema=423（UI增量383）、当前全文r3=5907、旧inline=9275 prompt tokens。新增引导仅旧目录增量的4.15%。r3普通20条 prompt9140/completion6054/total15194，inline同20条 prompt186170/completion6494/total192664：总token下降92.11%，prompt下降95.09%。缓存prompt分别7680与165888；cached包含在prompt内，不重复相加、不据此推断账单节省。UI20条共39次模型请求（19次额外目录往返）、146332 total tokens；Skill10条17请求/57267 token，故障10条19请求/12598 token。

网络整轮响应（非TTFT，受provider波动）：普通20条p50/p95=3488/5662ms，UI20条8425/12107ms，Skill10条8629/13979ms，故障10条6330/9162ms。额外往返成本真实存在；上线负责人仍须接受该延迟与费用。

## 性能、依赖与网络

设备：i7-13650HX，20逻辑处理器，Windows11，JDK21.0.12.1；Chrome158.0.8127.108，无CPU/网络节流。本机同时执行其他验证，数值只代表此环境。

| 项目 | 样本与p50/p95 | 解释 |
| --- | --- | --- |
| inline普通首个模型文本 | 100，285.32/386.55ms | 真实Harness/持久化，受控模型，不含外网模型 |
| on-demand普通首个模型文本 | 100，299.29/384.86ms | p50+4.90%、p95-0.44%；非浏览器端到端TTFT |
| on-demand UI完成 | 100，910.61/1120.80ms | 受控Harness，含额外一轮工具，非浏览器首见 |
| 浏览器inline普通首文本 | 100，1384.75/1910.64ms | 点击→REST/Inbox/SessionLog→模型→投影/SSE→可见正文；3对预热后交错测量 |
| 浏览器on-demand普通首文本 | 100，1383.71/1916.37ms | p50-0.07%、p95+0.30%；两模式均0 UI runtime下载 |
| 前端冷缓存首见 | 30，1623.14/3162.05ms | 新浏览器context、生产构建preview、受控投影；从导航到可见UI，不含真实模型 |
| 前端热缓存首见 | 100，682.74/1260.77ms | 同浏览器缓存，真实官方Renderer；点击数量可正常本地更新 |
| 浏览器准入+官方parser | 100，0.40/0.70ms | 146-byte采购程序；不冒充复杂最大预算样本 |

Node实际模型26个合法UI程序循环100次，准入+官方parser p50/p95=0.26/0.47ms。P0恶意语法/资源/超预算拒绝、结果4来源2并发/2MiB、滚动草稿及流式保留身份另有测试。后续补测普通浏览器端到端首文本100+100：使用两个独立既有测试后端（inline/on-demand），同样100ms首chunk/500ms完成的受控模型、生产前端preview，交错采样以减少时间漂移；结果如上，p50/p95均在≤10%退化门槛内。不是直接在模型边界测量，也不混入外网provider波动。证据`openui-browser-ttft.json`，命令`npx playwright test --config playwright.openui-latency.config.ts`。

同套件另以专用测试夹具挂载实际官方Renderer、宿主组件、原official/openui CSS与ThemeProvider，测最大500组件预算程序（15340 UTF-8 bytes，完整程序准入，不是绕过ReadModel的产品入口），100次RAF驱动本地Set更新并断言可见数量到100。正式样本冷启动一次51ms长任务；稳态0次>50ms长任务。帧间隔p50/p95为16.8/29.4ms，最大33.4ms；堆采样49,701,260→43,870,434 bytes，未强制GC，不据短测宣称长期无泄漏。帧间隔/全部长任务和堆采样原值见`openui-browser-resources.json`；早期未加载宿主CSS的观测另存initial，不替代正式样本。原ReadModel4096-byte门槛不变，大原始回答仍禁止激活UI；该专用夹具只测Renderer预算上限。

本地可执行的首文本/长任务/堆观测已经补齐。真实生产设备/网络、长会话/批准用户观察、原部署追踪与10分钟运维切换SLO仍保留发布门禁，不把本机受控测量当生产SLO。

构建与同机P0.1相比入口gzip102.20→103.38kB（+1.15%），UI594.85→597.66kB（+0.47%）；普通无UI不下载runtime、关render不下载runtime/不回取结果已测。保留大chunk警告。安装包MIT/OpenUI许可已核对；lockfile共10项license缺失、24项MPL-2.0等需按生产分发规则复核，未宣称全树许可清关。

本轮npm audit：23个受影响节点，17 high、6 low，critical0（包含传递影响，不是23个独立漏洞）。主要高危来自[Zod超大集合内存耗尽](https://github.com/advisories/GHSA-mrhx-c7xc-m3w5)与[Vite开发服务器/编辑器路径](https://github.com/advisories/GHSA-698v-4r3x-3vcv)等。OpenUI准入先限字节/AST/集合，再进入Zod；这不等于其他旧组件链路全部不可利用。Vite未用于生产服务，但开发面风险仍需处置；没有擅自npm audit fix/升级/正式豁免。审计JSON留本地，生产安全门禁未通过。

现有页面Google Fonts出站仍存在，UI新增资源URL/Markdown图像/OpenUrl未新增非宿主目的地；不能宣称整个应用零外网。OpenUI运行`publishObservability=false`；安装包postinstall有PostHog安装遥测，今后批准安装/CI应设置`OPENUI_TELEMETRY_DISABLED=1`或`DO_NOT_TRACK=1`。本轮没有重新安装依赖，未改用户全局环境；原Langfuse正文采集边界须单独审计。

## C1恢复、回滚与生产门禁

C1不是仅解码器：四个当前格式持久化案例均先接受on-demand、真正关闭实例、以inline接受模式重建，再沿原choice/approval继续。同requestId保持原turnId及完整pins；受控业务计数前0、审批后1；紧急关闭时业务事实继续、UI转Markdown。旧r1在当前manifest下也做了实际关闭恢复。原生压缩真实调用摘要模型；eviction低阈值使目录失去两次后关闭UI，全文执行恰2次；缺文件/hash损坏降级且保留原日志。

`openui-c1-recovery.jsonl`记录catalog hash、workspace、requestId/turnId、suspendedSeq/restoredSeq和实例数；源日志/Inbox位于其中的临时目录，未删除。另以8个独立JVM、隔离MySQL+实际SDK SQLite journal，在4组目录前/后×generation开/关场景完成prepare进程退出→resume新进程启动，4/4通过；记录不同PID、原metadata/turnId/seq与受控写入文件，证明跨进程持久化。证据`process-recovery/report.json`和每组原journal保留。隔离MySQL以实际Mapper再验证目录前/后挂起恢复2/2；V2–V25顺序24/24、3个现有MySQL集成测试补跑3/3。仅新本机数据库/数据目录，服务验证后已停止；真实部署数据库当前迁移状态仍未查验。

获批后的回滚操作材料（本轮没有执行生产操作）：

1. 记录运行commit、catalog hash、policyRevision、故障范围与接受中的requestId；保存源SessionLog/Inbox及既有MySQL备份策略。不要重新提交业务。
2. 先停止新on-demand接受：`chat.openui.generation-mode=inline`（若允许既有inline策略）；必要时`generation-enabled=false`紧急转Markdown。配置按原部署重启生效，不假设热更新。render/interaction可各自关闭；原choice/HITL审批保持。
3. 在线页面focus/visibility或30秒刷新收紧能力。验证普通问答、旧完整变体、待恢复新格式、原审批与ToolResult授权；不能靠UI开关撤销数据权限。
4. 如需代码回滚，只使用经验证的C1后端/匹配前端及r1/r2/r3资产，核对identity的SHA256。保留原workspace与数据库，不删除日志/回滚业务数据或V25。新格式启用后不得退到C0。
5. 使用原requestId/原choice或审批继续，核对业务执行次数和cursor；观察失败率、fallback、结果读取、重复写入及挂起数量。记录开始/结束时间。10分钟目标未做真实部署SLO演练，不能用本机测试时长代替。

P2申请必须补齐：数据治理负责人确认既有历史结果开放语义和范围；正式安全处置/豁免及分发许可、外网字体/安装遥测/原追踪审计；生产目标commit和V20–V25状态；目标网络设备/长会话性能复测（本地浏览器TTFT/长任务/堆已补齐）；接受UI额外往返代价；至少5名批准PC用户≥100轮并观察1工作日，H5单独批准；生产制品配置外置及C1运维切换演练；最后取得P2发布及投放名单审批。未批准前不启用生产按需或扩大灰度。


## Notion同步状态

开工、各阶段及最终交付均已按0.0.6同步并重新fetch核验。最终同步曾发生Transport closed/HTTP request failed，恢复连接后已补写并逐页核验：C0/C1已完成，主任务/发布材料待验收，生产门禁未勾完成。精确任务入口与故障恢复历史见[Notion同步记录](2026-12-08-openui-notion-sync.md)。方案/代码/报告仍以仓库为准，没有创建新schema或复制整份方案。
