# Agent 文件试用环境

## 文件试用登记迁移（A0/A1）

1. 空库按实际前置条件依次核对 V2 至 V25，确认 V3 已建表。存量库先备份并演练恢复，先升级所有写入者到能回查实际归属的版本。默认关闭文件执行和下载，不自动迁移。
2. 在目标库按实际排序规则运行 `SELECT session_id, COUNT(*) FROM agent_session GROUP BY session_id HAVING COUNT(*) > 1`。逐用户核对工作区日志、用户和 Agent、隐藏记录与登记行，逐字节核实大小写与孤儿。人工确认归属后按审批清单补登，不自动合并、改名、删除或覆盖。任何未决冲突均停止迁移。
3. 取得目标库写入授权后冻结全部写入者，复查冲突为零，手动执行 [V26](../src/main/resources/db/mysql/V26__agent_session_unique_session_id.sql)。核对 `SHOW CREATE TABLE agent_session` 和 `SHOW INDEX FROM agent_session`，确认原键和完整单列唯一键均存在。记录版本、脚本校验和、结果，隔离库验证并发和旧日志重开。DDL 失败保持停写，核实真实约束再处理。回退保留唯一键和归属校验。
4. 仅在独立空库的本机临时实例上设置 `FILE_SESSION_TEST_PORT` 和 `FILE_SESSION_TEST_PASSWORD`，使用专用空库 `file_session_isolated`。在 ag-ui 运行 `mvn -B -ntp "-Dtest=FileSessionOwnershipMySqlTest,FileSessionRegistrationTest,ChatFileSettingsTest" test`。原生测试会写入合成数据，使用后回收整个临时实例。未配置端口时 MySQL 用例跳过。

## 文件试用隔离配置

默认 `chat.files.enabled=false`、`chat.files.download-enabled=false`，普通启动不依赖 Docker。每个登记库单独预建互不嵌套、仅运行账号可访问的绝对目录，分别配置 `chat.workspace`、`chat.files.root`、JVM 参数 `-Dagentscope.state.home=...`。执行模式还需 `chat.files.image=仓库名@sha256:实际摘要`。首次使用空状态根会写入登记库和目录绑定，同机重建同名库也必须换新根。禁止在共享目录做试验。

在试用实例启用 `chat.files.enabled=true`。该实例的普通聊天也要获取容器。整个 JVM 使用同一个专用本地 Docker 引擎，确保启动 Java 的账号能运行 `docker version`。办公 Skill 只允许已审核、无附带资源且指纹匹配的绑定版本，核对方法见下文。

文件处理可与 MCP、Langfuse 同时启用。沿用原有 MCP 连接配置、用户权限与审批策略。与办公工具重名的 MCP 工具改用独立注册名。Langfuse 由 `langfuse.enabled` 控制，完整提示词和工具结果可能包含文件内容。试用请使用允许进入追踪系统的数据。HTML 附件下载与 HTML UI 生成是不同功能，后者仍有独立的追踪限制。

在 `/api/sessions/{id}` 下，`POST /files` 仅暂存，`POST /turns` 使用有序的 `attachment_ids`。另设 `chat.files.download-enabled=true` 才能通过 `GET /files` 列出成品、通过 `GET /files/{fileId}` 下载。两个开关均需在启动前配置。保留三个根目录下的绑定文件，下载模式也检查文件根与登记库的对应关系。

回退时先停收新请求，核实所有排队、审批中和运行中任务，包括没有显式附件的续问。等待或取消并确认容器已回收，保留原日志与归属校验，再关闭执行并重启。按原授权保留下载时，断开 Docker 复核已有成品的摘要、期限和访问权限。若发生隔离异常，同时关闭读取，先核对受影响的会话和残留容器。

在专用 Docker 环境从仓库根构建和自检，记录实际镜像 ID、依赖版本及限制。仅在 Linux 容器和 cgroup v2 上运行。自检只用合成数据，不挂载业务目录。

```powershell
docker build -t chat-office:a0 ./ag-ui/office-image
docker image inspect chat-office:a0 --format '{{json .RepoDigests}}'
docker run --rm --network none --read-only --cap-drop ALL --security-opt no-new-privileges --pids-limit 128 --cpus 1 --memory 2g --memory-swap 2g --tmpfs /tmp:rw,size=128m --tmpfs /workspace/work:rw,size=256m,uid=10001,gid=10001 --tmpfs /workspace/outputs:rw,size=128m,uid=10001,gid=10001 chat-office:a0 timeout -k 5s 180s python3 /opt/office/smoke.py
```

## IDEA 本地启动

1. 核对 V26 唯一键、Docker 引擎与上方镜像自检。已有本地参数文件时沿用它。首次配置时将 [参数示例](files-local.args.example) 复制到仓库的 `ag-ui/.agentscope/files-local.args`，替换三处绝对路径和镜像摘要。Windows 路径使用正斜杠，三个目录须提前创建并符合上方隔离要求。示例开启扩展格式，按需关闭。
2. 在 IDEA 的 ChatApplication 运行配置中选择「修改选项 → 添加虚拟机选项」，在 VM Options 加入 `@D:/你的仓库路径/ag-ui/.agentscope/files-local.args`，替换为实际路径。路径含空格时用双引号包住整个参数。「有效配置文件」可留空。参数文件仅供本机使用，MCP 和 Langfuse 沿用应用配置。
3. 启动后端，在 frontend 目录运行 `npm run dev`，登录默认 PC 工作台。输入框旁应显示「添加附件」，只开 XLSX 时显示「添加 Excel」。若未显示，核对当前启动参数、登录后的 `/api/chat/ui-capabilities` 响应及前端是否使用默认窗口化聊天。

## 容器和文件处理验收

从上方输出选择本次构建的 `chat-office@sha256:…`，没有仓库摘要时先核对镜像存储与来源。只在当前 PowerShell 进程设置 `OFFICE_TEST_IMAGE`。构建标签和配置 ID 均不能代替仓库摘要。以下命令从仓库根运行。

```powershell
$env:OFFICE_TEST_IMAGE = docker image inspect chat-office:a0 --format '{{index .RepoDigests 0}}'
if ($env:OFFICE_TEST_IMAGE -notmatch '^chat-office@sha256:[0-9a-f]{64}$') { throw '请核对本地办公镜像摘要' }
Set-Location ag-ui
mvn -B -ntp "-Dtest=OfficeDockerTest,OfficeExcelIntegrationTest,OfficeToolExposureTest,OfficeExitTest,FileTurnRecoveryTest" test
```

逐类核对测试是否实际运行。未指定镜像时，Docker 用例会跳过。镜像自检在中文缺字时失败。四个独立 JVM 使用脚本模型与合成文件，每轮在隔离 H2 重建同一归属，验证持久日志重开、正式文件只读、四轮 Excel 交付、鉴权下载和按部门逆序关联。

`OfficeExcelIntegrationTest` 还会重开四轮日志，在内存副本中追加十组普通对话，用较低阈值触发 SDK 原生压缩。检查首轮原文离开近期上下文、脚本摘要保留两份原件和四份成品的引用、原日志条数不变。摘要脚本只回显输入中出现的文件 ID。真实模型能否正确保留引用、区分原件和旧版、在歧义时追问，仍须另行验收。

## 桌面验证

默认窗口化 PC 通过能力接口展示上传与下载。每条消息最多 5 份 XLSX，每份最多 10 MiB，合计最多 20 MiB。切换会话会清空未发送附件。回执不确定时先核对原请求，原键重试不再上传。已交付版本按轮次显示，下载仍需服务端逐次鉴权。

在 frontend 目录按根 README 准备脚本后端的测试类路径，确认 18087 和 15173 端口空闲后执行以下命令。文件交互使用接口拦截，工作簿内容由上面的 Docker 用例核验。

```powershell
npm test
node node_modules/typescript/bin/tsc --noEmit
node node_modules/@playwright/test/cli.js test chat-files-pc.spec.ts chat-files-recovery.spec.ts submission.spec.ts
```

保留当前进程的 `OFFICE_TEST_IMAGE`，在 ag-ui 完成 `mvn test-compile` 后，在 frontend 运行 `node node_modules/@playwright/test/cli.js test --config playwright.office.config.ts`。该配置使用独立的 18089 和 15179 端口，不复用已有后端。浏览器上传两份合成工作簿，刷新页面后逐轮下载四份成品，最后再次核对首版字节。测试后端使用固定测试身份和独立 H2，脚本按轮次从引用与回执取 ID，每次启动只服务这一条四轮用例。临时目录前缀为 office-desktop-。

## 扩展格式与说明型 Skill

文件模式默认只收发 XLSX。扩展格式在 `application.properties` 中分别默认关闭，上传和交付还受执行总开关控制，读取另受下载开关控制。PC 根据服务端返回的 `files.inputFormats` 展示选择范围，旧版仅返回两个布尔值时按 XLSX 处理。

| 独立开关 | 上传 | 成品 | 核验重点 |
| --- | --- | --- | --- |
| `chat.files.csv-enabled` | CSV | CSV | UTF-8、引号、列数、合并行数与合计 |
| `chat.files.docx-enabled` | DOCX | DOCX | 非宏、无加密，指定段落与表格保留 |
| `chat.files.pdf-enabled` | PDF | 无 | 同一固定镜像中无挂载预检，转换 Word 另开 DOCX |
| `chat.files.txt-enabled` | TXT | TXT | UTF-8、中文与换行 |
| `chat.files.md-enabled` | MD | MD | UTF-8、中文与换行 |
| `chat.files.html-enabled` | 无 | HTML | 下载附件，不调用内嵌预览服务，原 HTML UI 策略独立 |

开关更改前排空执行。关闭单项后相应版本不再列出或下载，下一次获取会话执行租约前移出挂载目录。重新启用并再次获取租约时，核验尚未过期的实体后恢复挂载，原 ID、过期时间保持不变。关闭执行且保留下载时仍需保留允许读取的格式开关。

### 可单独导入的样本

| 源文件 | 指纹配置 | 格式条件 |
| --- | --- | --- |
| [spreadsheet](skills/spreadsheet/SKILL.md) | `chat.files.spreadsheet-sha256` | XLSX，CSV 另开 |
| [document](skills/document/SKILL.md) | `chat.files.document-sha256` | DOCX |
| [pdf](skills/pdf/SKILL.md) | `chat.files.pdf-sha256` | PDF |

以上目录各自只有一份 SKILL.md。单独选取对应入口，保持原名，分别审查正文。仓库没有自动导入、绑定或发布步骤。导入草稿、发布版本与绑定到 session-chat 是不同操作，均需另行授权。

1. 审核时确认版本没有脚本、附加资源或外部依赖。以导入后实际存储的版本主键和完整正文为准。保留空行、换行符与尾部空白，不能使用文件摘要或包版本号代替运行时指纹。
2. [VersionedSkillRepository.fingerprint](../src/main/java/com/beyondzy/demo/config/skill/VersionedSkillRepository.java) 对纯说明版本按 UTF-8 计算 `SHA-256(十进制版本主键 + LF + skill_content + LF + "{}")`，输出小写十六进制。在已获授权的隔离 MySQL 上可按已核实的版本主键做只读核对。下方问号是绑定参数，且查询仅适用于无额外资源的版本。

```sql
SELECT v.id, v.skill_name,
       LOWER(SHA2(CONVERT(CONCAT(CAST(v.id AS CHAR), CHAR(10), v.skill_content,
                                CHAR(10), '{}') USING utf8mb4), 256)) AS content_hash
FROM ai_skill_version v
WHERE v.id = ?
  AND v.skill_name IN ('spreadsheet', 'document', 'pdf')
  AND NOT EXISTS (SELECT 1 FROM ai_skill_version_file f
                  WHERE f.version_id = v.id AND f.file_kind <> 'SKILL');
```

3. 经审批配置指纹后，用有权用户核对 `GET /api/chat/skills` 返回的 `name` 和 `contentHash`。未授权、未发布绑定、功能关闭、带资源、空指纹或版本变化均不应取得该技能。新版本需要重新审核。避免把用户正文、令牌或完整运行日志附在验收材料里。

### 本机扩展回归

在 ag-ui 目录保留 `OFFICE_TEST_IMAGE` 后运行 `mvn -B -ntp "-Dtest=ChatFileFormatsTest,OfficeDockerTest,LocalChatFilesTest,HtmlArtifactExitTest,OpenUiDefaultsTest" test`。核对 Docker 用例没有跳过。混合页样本使用可提取文字和无文字层空白页，不包含 OCR。浏览器的格式选择走接口拦截，格式处理走真实容器和受限交付工具。测试后以 `docker ps -a --filter label=chat.files` 核对容器回收。
