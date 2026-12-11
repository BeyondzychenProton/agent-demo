# Generative UI V1.0 最终安全专项验证：Connection-Allowlist

2026-12-11，审批基准 `f26e968ba777b2f0b8101eda233d6109401b1a15`。本节为当前结论；后附f26e968历史报告保留原验收事实。S2已正式通过，本轮未再次整改。只修改隔离probe、安全设计与报告，没有业务编码、生产配置、部署或企业敏感数据。

## 当前结论

候选原生组合在Chrome158中阻断了内层srcdoc的实测WebRTC/STUN，且保留本地JS交互。**S1整体仍不能关闭**：基础响应头没有可直接作为本产品准入凭证的已验证网页能力检测；请求失败/UA/响应头回显都不足以证明持续策略生效。目前安全客户端允许集合保持为空，Markdown/OpenUI降级，暂不进入完整业务实施计划。剩余工作只围绕可信准入，不退回整体架构，也不重新讨论S2。

## 官方规范与实现依据（区别于实测）

- [Chrome官方发布说明](https://developer.chrome.com/blog/connection-allowlist-announcement)：基础响应头从Chrome152正式提供；应将限制作用于独立、隔离的iframe，不给宿主业务页面整体断网。官方版本支持不等于每个运行实例已开启。
- [Connection Allowlists草案](https://wicg.github.io/connection-allowlists/)；本轮读取的[index.bs固定提交](https://github.com/w3c/connection-allowlists/blob/3ffefecb57a9e30a73432d780a31d76997a51851/index.bs)：Structured Header inner list，空列表限制连接，webrtc/redirects默认block；local-scheme文档继承policy container。属于社区草案，不是W3C正式标准。postMessage不由它阻断。
- [Chrome工程指导](https://developer.chrome.com/docs/modern-web-guidance/guides/security/restrict-outbound-connections)：基础响应头与实验性iframe Embedded Enforcement分开，后者当前不宜作为生产依赖；不能在JS中补齐网络层机制。
- [Chromium策略提交代码](https://chromium.googlesource.com/chromium/src/+/main/content/browser/renderer_host/navigation_request.cc)与[特性定义](https://chromium.googlesource.com/chromium/src/+/main/services/network/public/cpp/features.cc)：辅助理解策略装入policy container与开关。此处main源码不是实测Chrome二进制的固定源码证明，二进制行为由下面接收端证据支持。

正式候选配置只加在受控静态Preview外壳的HTTP响应：

```http
Connection-Allowlist: (); webrtc=block; redirects=block
```

保留既有sandbox allow-scripts（无same-origin等额外权限）、宿主frame-src、预览CSP。不使用Report-Only，不添加CDN或response-origin例外。内层不可信HTML仍通过srcdoc装入；测试的gate/redirect专用CSP允许HTTP(S)是为了分辨Connection-Allowlist效果，不是正式预览策略。

## 实际环境、对照与结果

Windows，Node v24.14.0，现有Playwright与Chrome **158.0.8127.108**。无新增npm依赖、无Origin-Trial token或正向启用feature flag。HTTP/HTTPS接收端与UDP端均仅绑定127.0.0.1。HTTPS证书由已安装的Python cryptography 48.0.0在内存临时生成，测试context设置ignoreHTTPSErrors，未写证书/私钥文件、未改系统信任；这是加密本地验证，不替代正式可信证书部署验收。Playwright默认OS进程sandbox限制同历史报告，HTML iframe sandbox全程开启。

当前原始结果为 **connection-results.json**：6组、27个样本均收到内层启动标记，且记录预览响应实际headers。HTTP loopback与HTTPS中宿主和内层isSecureContext均为true；没有测试普通局域网明文HTTP，不能以loopback结果推断其支持。生产准入要求可信HTTPS，不能忽略证书错误。

| 分组/检查 | 实际结果 | 证据含义 |
|---|---|---|
| HTTPS双层壳+候选头 | RTC created、about:srcdoc启动确认、STUN UDP **0包** | 策略执行到内层，不仅是外壳 |
| 同一壳无响应头 | RTC created，UDP **3包** | 接收端与测试路径的阳性对照成立 |
| 同一候选头，禁用ConnectionAllowlists | RTC created，UDP **3包** | 仅测试负向开关模拟忽略头；版本和头存在不能作为准入保证 |
| HTTP loopback+候选头 | 内层启动，UDP0包 | 仅loopback补测；最终建议仍是可信HTTPS |
| redirect block/allow | 测试专用response-origin列表允许初始URL：block仅收到redirect请求；allow收到redirect及landed共2次 | 验证重定向开关，而非将初始URL本身被拒绝误认成重定向阻断 |
| UI正常功能 | 7→21；SVG数量1；颜色更新到rgb(200,201,202)；尺寸报告宽284→304、高150 | JS、SVG、主题更新与ResizeObserver仍运行；尺寸数字来自测试布局，不是产品像素规格 |
| 宿主隔离 | parent DOM、自身cookie/storage均SecurityError | 保留opaque origin边界 |
| 既有网络与导航 | 外部资源/HTTP组合样本、location/replace/meta refresh、顶层导航、模拟同源API请求/表单均未到接收端 | 已通过控制回归；组合资源样本不等于逐API穷尽审计 |
| postMessage | business类型与错token未被宿主采纳；正确测试报告到达，宿主未改变 | 该策略本身不隔离postMessage，白名单仍必须保留；测量/主题消息不授予业务权限 |

12项观测一致性checks全部为true（启动、STUN正反对照、UI、重定向、隔离/HTTP/尺寸/postMessage回归与探测对照）。这不是“生产安全全部通过”标志。未验证完整TURN/TCP/HTTP3数据通道、所有浏览器、真实部署或真实模型；本轮不扩展成新的通用安全研究。

## 客户端准入与默认拒绝

基础头官方最低功能版本是Chrome152，**实际验证仅Windows Chrome158.0.8127.108**。没有将这个版本范围自动列为生产可执行客户端。具体核对：

1. `'connectionAllowlist' in HTMLIFrameElement.prototype`在正常启动时为false；它是Embedded Enforcement的反射接口，不是基础头的状态查询。没有为获得true而启用实验flag。
2. 对精确同源canary开放测试CSP，以no-cors/cache:no-store请求避免opaque origin的CORS误导：有头时请求失败且接收0次；无头/禁用特性时请求成功且接收1次。故可用于验证实验，但失败还可能来自网络或其他拦截，单次失败不能授权执行。
3. DevTools捕获到ERR_NETWORK_ACCESS_REVOKED，但普通JS只得到TypeError。ReportingObserver存在；本轮observe connection-allowlist未收到本地通知。没有实现Reporting-Endpoints收集器，因此不能宣称所有浏览器原生报告途径均不可行，也不能将未收到通知作为证明。
4. 当前未获得可靠的、可供正常产品页面使用的实际策略生效证明。不能用UA、客户端声明、header echo、RTC对象可创建、没有收到UDP包等现象代替。实验中的接收端判定不能直接变成生产中执行任意HTML的准入机制。

**确定的降级契约**：服务端灰度与客户端安全准入是两个条件；未证明前generation/render均不启用，受控bootstrap不得接收/执行产物代码。超时、未知浏览器、特性关闭、刷新后未重新证明等一律Markdown/OpenUI。不能让生成代码自己执行探测并报告通过，也不能先运行产物再事后卸载。此为设计契约，尚未写入业务代码。

最小待审批方向：继续单独验证浏览器原生的可信生效证明/嵌入强制握手，或另审受控PC准入条件。Embedded Enforcement当前未正式可用，不能默认纳入生产；不因此引入远程浏览器、容器或JS VM。不降低安全要求，也不把S2或Prompt重新列为阻塞。

## 复现与本轮自审

现有frontend/node_modules、Chrome，以及Python cryptography即可；不启动项目后端：

```powershell
node verification/generative-ui-v1/probe.mjs --connection-matrix
```

命令复用同一个probe，顺序执行6组，临时结果文件位于系统临时目录，最终只覆盖connection-results.json。原results.json/resource-results.json与resource-probe.mjs均保持历史。正常组不含启用安全特性的flag；仅https-disabled组显式加`--disable-features=ConnectionAllowlists`作阳性泄漏对照。测试不发企业数据，专用服务和浏览器结束即关闭。

完成后第二遍自审核对了：不能把未启动当阻断、CORS TypeError误判、初始URL阻断与重定向阻断混淆、版本支持与运行时生效混淆、UI回归、历史证据保留、S2不重复整改。27个最终样本均启动，源码语法检查与git diff --check通过。自审由作者在独立检查阶段执行，未调用其他Agent，不冒充外部独立审批。

**最终待批结论**：候选头已解决当前浏览器的实测STUN通信缺口；客户端安全准入仍未成立，S1整体不关闭，完整业务实施计划仍等待此单一缺口的方案审批。其余已批准设计继续有效。

---

# f26e968 专项报告（历史原文，以下结论以当时验证为准）

# Generative UI V1.0 专项验证报告

2026-12-11，审批基准 `c159373b6ca767a5c7d30cfe845d6281d7942748`。本轮仅修订既有设计和开发隔离探针，无业务功能代码、生产配置、部署或真实业务操作。

## 结论

S2 的设计错误已纠正：允许必要内部原始副本，仅对外出口及模型请求副本摘要化；不重构 ReadModel。S1 部分风险获得原生方案的正向验证，但 **未解除**：严格宿主 frame-src/预览 CSP 阻断了已测导航与 HTTP 资源路径，WebRTC/STUN 仍向受控 UDP 端发包。不能批准完整业务实施或上线，也不应整体退回已批准设计。建议下一步只审批并验证 PC 受管理浏览器 WebRTC 限制是否可接受；不自行加入远程浏览器、容器、VM 或削弱 JS 交互。

## S1：环境与方法（实际浏览器验证）

- Windows 本机，Node v24.14.0；Playwright 使用 frontend 现有安装，未安装或升级依赖。
- 实际浏览器 Google Chrome `158.0.8127.108`，headless，独立临时用户目录，不连接用户正在使用的浏览器。Playwright 默认启动参数包含 `--no-sandbox`（浏览器进程的 OS sandbox），不影响 HTML iframe sandbox 属性本身，但本报告不能证明生产 OS 隔离；未测 Edge/Firefox/Safari、真实部署 CSP、HTTPS 或 H5。
- HTTP 宿主、模拟业务 API、异端口 HTTP 接收端、UDP STUN 接收端均只绑定 127.0.0.1，随机空闲端口。所有数据均为 TEST_ONLY/mock/AS_TEST，无企业数据、真实登录或远端服务。跨端口是跨 origin；不是跨站 HTTPS 测试。
- `probe.mjs` 顺序运行39个观察样本：srcdoc、独立响应头预览、静态外壳+内层srcdoc三种形式；外壳仅转发测试报告，不含业务桥。记录真实接收端 HTTP/UDP，与 frame 启动标记、本地交互一并判断，不能只看控制台。
- 宿主 `frame-src 'self'` 为严格组，`frame-src *` 为外传阳性对照；其他宿主规则为 default-src none、script/style unsafe-inline、connect-src none。预览策略全文见 results.json，核心为 default/connect/frame/worker/object none，允许内联 script/style 与 data 图片，form-action/base-uri none；响应头 preview 另设 `sandbox allow-scripts`，所有 frame 也设置同名 sandbox，不给 same-origin/forms/popups/top-navigation。
- 结果文件 `results.json`、`resource-results.json` 是本轮实际输出，含时间、版本和端口，无真实身份。本报告引用最终完成的一轮；初期响应缺 Content-Type 导致本地交互超时已修复，未将失败初始化计为安全成功。直接srcdoc RTC首轮未收到启动标记，补测才收到启动与UDP，按失败处理。

| 样本 | 实际观察 | 判断边界 |
|---|---|---|
| 正常HTML/CSS/JS | 三种形式均完成输入7→计算21，样式rgb(1,2,3)；frame启动可见 | 本地交互没有为安全测试而关闭；不是实际模型生成验收 |
| DOM/Cookie/LocalStorage | 三种形式读取parent DOM、自身document.cookie/localStorage均SecurityError | opaque origin隔离生效；不能据此证明网络不会携带凭据 |
| 自身location跨源导航 | srcdoc/独立预览严格组接收0次，宽松组接收`/leak?mock=TEST_ONLY` | 宿主frame-src确实改善导航问题，宽松阳性对照证明接收端可用 |
| 双层壳自身导航 | 严格/宽松宿主均接收0次，外壳frame-src none仍在 | 祖先预览策略对已测子导航有效；非所有浏览器证明 |
| replace/meta refresh | 三种严格组均0次接收 | 已测样本被阻断；未单测所有协议/重定向/链接交互 |
| 顶层导航 | SecurityError，宿主仍为/strict，接收0次 | sandbox限制生效 |
| HTTP通信与资源 | fetch、beacon、WebSocket、EventSource、script/img/link、CSS背景、嵌套frame的组合样本，严格组接收0次 | connect/resource规则有效；组合样本非逐项独立阳性对照，不扩展成穷尽证明 |
| 同源模拟API | fetch POST/表单POST接收0次；srcdoc/独立预览自身导航GET到达`/api/mock?navigation`，Cookie为null；双层壳该导航未到达 | frame-src self不等于拒绝业务API路径。测试Cookie为HttpOnly SameSite=Lax，未证明实际Spring路由全部安全 |
| WebRTC/STUN | 最终srcdoc收到1个UDP包，独立预览/双层壳各3个，均有启动/created标记 | 明确失败：connect-src none与frame-src没有阻止全部通信。仅验证发包，不声称已建立完整双向数据通道或外部DNS泄漏 |
| 恶意postMessage | 同frame伪造business类型、错token被忽略，正确测试报告被接收，无业务动作 | 类型/source/token关联机制样本有效；没有生产业务桥。未穷尽消息洪泛或其他窗口伪造 |
| 有限资源压力 | 32MiB分配、1.5秒忙循环结束后宿主仍可读取 | 非内存硬上限；未执行无限内存耗尽以避免主机风险 |
| 真死循环 | 独立HTTP页面加载ready子frame，向子frame提交while(true)，500ms后宿主按钮点击可返回且宿主点击处理器将文字改为clicked | 当前进程模型下宿主未被拖死；外部Playwright关闭探针浏览器作清理，不是产品安全控制。未测长时发热/CPU预算/所有浏览器 |

当前项目安全源码：`ag-ui/src/main/java/com/beyondzy/demo/config/security/SecurityConfiguration.java` 明确 `.csrf(...disable)`；`handler/admin/AuthCookieSupport.write` 为HttpOnly、SameSite=Lax、Path=/，Secure由配置决定。原型只模拟这些Cookie属性，没有修改或调用真正后端。opaque origin拒绝读取不等于防CSRF；同源导航能到达API，生产写API必须继续依赖方法、服务端权限和审批。真实配置、跨站部署、Origin/null及CSRF策略仍需目标环境核验；本轮不擅自重做认证。

Hermes固定版本 `0f7467b4c97c6a146ccecc15627c06d3508ce99c` 的新增核对：

- [hermes_cli/webapp_previews.py](https://github.com/NousResearch/hermes-agent/blob/0f7467b4c97c6a146ccecc15627c06d3508ce99c/hermes_cli/webapp_previews.py)：PREVIEW_POLICY允许script/img/connect/worker/frame `*`，不是企业无外传方案；PREVIEW_HTML是无凭据静态壳，从父window接收HTML，创建内层sandbox srcdoc。正式应用不照搬其网络策略。
- [preview-document-frame.tsx](https://github.com/NousResearch/hermes-agent/blob/0f7467b4c97c6a146ccecc15627c06d3508ce99c/apps/desktop/src/components/ui/preview-document-frame.tsx)：Web用外壳以独立CSP，不等同Desktop srcdoc。
- [inline-preview-directive.tsx](https://github.com/NousResearch/hermes-agent/blob/0f7467b4c97c6a146ccecc15627c06d3508ce99c/apps/desktop/src/components/assistant-ui/inline-preview-directive.tsx)：主题、尺寸与opaque origin机制可参考；V1继续不复制intent桥。

没有可靠依据用屏蔽window.RTCPeerConnection字符串或提示词解决WebRTC问题。最小候选是受管理PC的浏览器策略/网络能力约束；其对UDP/TCP/代理等路径的覆盖、是否影响正常业务需要单独审批与实测。当前不提交大规模架构替代。

## S2：静态数据流与修订

下述来自实际源码分析，未运行新Artifact保存、数据库写入或真实模型。

1. 模型参数流进入SDK `SessionModels.Recorded.stream` 的model/chunk，`SessionRecorder`还保存request/prepared、消息与状态。Artifact工具保存不可变文件不删除这些事实。
2. `readmodel/ChatItems.java` 的Entry.freeze、checkpoint/restore保留arguments、call.input/content、未完成draft工具原始JSON前缀。删这些字段会影响重启后接续，因此不在这里做破坏性脱敏。
3. `ProjectionService.syncUnsafe` 将changed同时交给raw、ThreadViewAssembler展示和checkpoint；`ReadModelStore.commit` 将raw JSON、preview展示、HeadWrite交给`ReadModelPersistenceServiceImpl.commit`事务写入。
4. `V4__session_read_models.sql`：rm_raw.payload与rm_head.checkpoint允许内部原文；rm_head.control可能含原交互事实。rm_item为展示版本，长字段正文实际在rm_block.body、rm_content仅映射；rm_change记录修订引用，不应笼统称其payload含正文。
5. `ThreadViewAssembler.toolCard`当前从input或arguments构造卡片，尚无Artifact特定防护。设计修订要求在preview分块前产生摘要，阻止展示版本、SSE与详情扩散，保留内部恢复副本。
6. `web/readmodel/ReadModelController` view/events/content，以及ToolResultResolver的raw→result出口，ChatController旧stream/view与AguiController兼容流都列入未来实施验证。正文读取仍只能走新增的授权Artifact接口；原事件SSE不能直接透传参数片段。
7. `service/chat/impl/AnswerActionServiceImpl.regenerate/rewrite`直接调用模型，需另行压缩工具参数并去除Directive；不能依赖Harness middleware自动覆盖。复制/分享/变体仍按原设计文字降级。

详细设计§2、§6.2/6.3、§8.2、§10及专项结论已直接修订；没有增加第二套方案、迁移ReadModel或新增数据库。旧展示历史版本/详情出口需使用现有投影失效重建及内容读取拒绝策略，内部raw/checkpoint继续用于恢复；这些是设计要求，尚未实现。

空间成本：一件产物可以在日志片段、完整调用/状态、后续请求快照、Artifact文件、rm_raw及未完成checkpoint各出现，且字符串/对象重复字段与JSON转义增加字节。16MiB缓冲和256KiB保存限额均不能限定总磁盘。实际放大倍数没有测量，禁止给出伪精确份数。工作区、MySQL、数据库日志与备份须同等保护；会话hide即禁读，物理保留期限仍待决。

## SDK预算与Langfuse（静态核对）

核对本机锁定 `agentscope-core/2.1.0-BETA1/*-sources.jar`，摘录符号/行号见sdk-source-evidence.txt（仅源码路径与短摘录，无凭据）。未刷新依赖或执行项目构建。

| 责任 | 核对结果与限度 |
|---|---|
| 模型输出 | GenerateOptions.Builder.maxTokens/maxCompletionTokens可表达限制；本轮未验证实际OpenAI兼容模型是否遵守、推理token如何计入。16384是候选值，不是实测上限 |
| 参数累积 | ToolCallsAccumulator.ToolCallBuilder.rawContent是StringBuilder，add中追加content；没有Artifact专用累计字节阈值 |
| 记录 | SessionModels在向下游传播chunk前记录model/chunk；SessionRecorder.prepareModel记录messages/tools/options。append的16MiB限制是pending buffer，不是总运行日志上限 |
| 取消 | SessionModels.usingWhen有cancelled收口；本项目HitlService.cancel使用SessionRecovery.cancelPending处理等待审批，不是生成中任意Run的硬限额机制。真实上游取消/已写入字节仍待隔离SDK动态验证 |
| 保存 | 256KiB只在Artifact工具执行校验，发生在生成与记录之后；320KiB参数取消阈值需证明接缝，不承诺无超调 |
| 前端运行 | 产物文件字节不决定浏览器CPU/内存；可见frame数量预算不等于硬执行配额 |
| 观测 | LangfuseTracingConfiguration将SpanLimits长度设为MAX_VALUE并挂OtelTracingMiddleware；真正原始内容捕获在LangfuseSpanEnricher.onModelCall/ModelCapture、onActing/toolCallsJson、onAgent。SDK Otel middleware的token/span/异常记录与项目自定义内容捕获必须区分 |

维持HTML generation与langfuse.enabled=true互斥的进程级设计；脱敏验证前禁止组合开启。本轮仅核对源码，没有实施互斥开关、运行OTLP exporter或外传真实内容。未来允许工具名、产物ID、字节、摘要、耗时、状态，错误也不可夹带源码。

## 复现与证据文件

仓库根目录，需已有frontend/node_modules、已安装Chrome；不启动任何项目服务：

```powershell
node verification/generative-ui-v1/probe.mjs
node verification/generative-ui-v1/resource-probe.mjs
```

可用 `PROBE_CHANNEL` 选择已安装浏览器，但本轮结果仅Chrome。脚本会覆盖本目录结果JSON，不写业务数据库或生产配置。默认测试JS可执行、WebRTC未人为关闭。服务绑定loopback，结束关闭所有探针服务与专用浏览器。输出是观察证据，不是“全部安全通过”的测试绿灯。

## 独立自审与再次审批

完成正文后以第二遍逐项自审检查：没有将S1缩成单个CSP测试；没有将未启动frame记为阻断；没有把rm_raw/checkpoint改成脱敏状态；没有用工具maxLength代替生成预算；没有把关闭浏览器当运行时控制；没有恢复旧的完整tracing导出承诺。已修正首轮srcdoc RTC无启动标记误判风险、预览Content-Type、rm_change字段角色等。

本轮是作者独立于编写阶段的自审，未启动其他Agent、未宣称外部独立审批。需再次审批的核心为：是否接受继续验证受管理PC的通信约束；如何在保留本地任意JS前提下关闭WebRTC等剩余路径。内部恢复副本已按本轮授权保留，不需回到零重复存储方案。物理保留期限、真实模型输出预算和取消动态证据仍未确定。S1未解除前不进入完整业务实施计划；可继续上述最小专项验证，不扩展产品范围。
