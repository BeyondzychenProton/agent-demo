# MySQL 表说明

手动迁移顺序：V2 → V3 → V4 → V5（`auth_session`）。应用启动也会确保 `auth_session` 存在并写入种子用户。

会话事实（事件、checkpoint、inbox）写在每个用户的工作区里：`chat.workspace/<userId>/.agentscope-runtime/`。这是 Harness 默认的 `WorkspaceSessionLogStore`，隔离范围是 `IsolationScope.USER`。应用通过 SessionLog API 读取，不解析里面的 SQLite 或提交文件。

V27 后，`agent_session` 维护归属、标题、最后用户提交接收时间和侧栏偏好。旧表 `agent_session_object` 仅供迁移读取，保留原表和数据。`display_*` 和 `rm_*` 仍是可重建的展示读索引。已有 MySQL 日志不会自动迁进工作区。

新环境不再创建 thread_catalog。旧环境中的同名表不会被程序读取，也不会自动删除。确认新版本的会话列表、标题和重启恢复正常后，可由数据库管理员执行：

    DROP TABLE IF EXISTS thread_catalog;

用户表 app_user 由 V2 维护；登录会话表 auth_session 由 V5 维护（应用启动也会 `CREATE TABLE IF NOT EXISTS`）。浏览器登录后通过 SecurityContext 的 userId 绑定 agent_session / 读模型命名空间。展示兼容接口继续使用 display_*，当前页面继续使用 rm_*。

## V27 会话目录切换

使用 Java 21 和本次构建的 Spring Boot JAR。新库按版本执行到 V27，空库无须回填。本分支从 V25 升至 V27，不依赖文件处理分支的 V26 唯一键脚本。已有数据的环境按以下顺序操作，禁止新旧实例混写。

1. 先确认 V2、V3 及至 V25 的现有升级，暂停所有写入和后台会话任务，备份两张会话表与同一时点的完整工作区。确认挂载的是 `chat.workspace` 根目录，下一层是数字用户目录。只有旧 MySQL 日志的环境需先完成日志迁移。
2. 执行一次 [V27__agent_session_catalog.sql](V27__agent_session_catalog.sql)。MySQL DDL 会自动提交，中断后先核对列和索引，仅续跑缺失项。
3. 在能访问该挂载和对应数据库的受控终端，通过环境变量 `CATALOG_JDBC_URL`、`CATALOG_DB_USER`、`CATALOG_DB_PASSWORD` 注入连接。JDBC URL 指向目标库并设置 `serverTimezone=Asia/Shanghai`，不要将凭据写入脚本。依次运行下列命令，每步确认退出码为 0 和汇总数量符合预期再继续。工具不启动应用，不执行会话。Linux 示例中的两个路径变量由部署环境提供。

```sh
sh migrate-session-catalog.sh check "$APP_JAR" "$CHAT_WORKSPACE"
sh migrate-session-catalog.sh apply "$APP_JAR" "$CHAT_WORKSPACE"
sh migrate-session-catalog.sh verify "$APP_JAR" "$CHAT_WORKSPACE"
```

Windows PowerShell 可直接运行同一入口，将第一个业务参数依次替换为 `check`、`apply`、`verify`。

```powershell
java "-Dloader.main=com.beyondzy.demo.session.SessionCatalogMigration" -cp $env:APP_JAR org.springframework.boot.loader.launch.PropertiesLauncher check $env:CHAT_WORKSPACE
```

4. `check` 和 `verify` 不写库。工具按用户核对归属，扫描 Inbox 的用户 submit，仅无有效提交时从执行日志识别旧消息。历史名称来源记为 3，保留标题版本和自动命名领取状态。未登记且归属无冲突的有效历史会话在 apply 时补登记。隐藏优先于置顶。无有效提交的空会话不展示。发现冲突、缺失用户或挂载不全时，先核实原始数据，不能靠删除行跳过检查。
5. `apply` 在单个事务内回填，失败回滚。停写期间可重复执行，已有目录不一致时拒绝覆盖。核对 `scanned`、`empty`、`visible` 和源工作区规模，`verify` 要求 `changes=0 missingSessions=0 missingUsers=0`。抽查历史标题、置顶、隐藏和排序后再启动新版本，刷新页面清除旧游标。不要删除旧表。

切换后不再运行历史 apply。若 Inbox 接收成功但目录更新失败，下次提交会尝试补齐。也可停写后用同一脚本的 `repair` 模式补齐已登记会话的缺失标题和滞后时间，不读取旧对象，不覆盖现有标题和偏好，不重发消息。

切换前回退可继续使用旧版和原对象表，新增列及索引可保留。切换后若已有写入，旧表不会同步新标题和偏好，须先停写并核对增量，不能直接覆盖新数据。
