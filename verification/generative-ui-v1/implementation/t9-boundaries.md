# T9：分享与独立重写边界

基线：`0c9d8a9ef730449854fd2015d4a41a946ec88ce4`。日期：2026-12-11。

HtmlArtifactMarkdown 使用 CommonMark 顶层独立纯文本段落判断唯一的合法 html-artifact 引用，替换为 `[可视化：仅在原会话查看]`。围栏、列表、引用和行内代码示例仍为普通文字。

分享预览、冻结、新旧快照读取和公开HTML渲染均执行文字降级；数据库旧快照不需要迁移，读取兜底不附源码、artifactId或授权URL。公开页不能通过shareKey取得Artifact读取身份。

独立重写在建立模型资料前删除Directive，并按真实工具调用/结果配对排除HTML工具结果；ToolUse参数本来不作为Text资料复制。toolChoice=None保持，输出再执行Directive转换，不修改源回答和源日志。普通业务工具结果、成功/失败事实保持。

HtmlArtifactBoundaryTest 覆盖静态示例、新冻结快照、模拟旧快照与公开HTML，以及捕获真实独立重写调用的模型请求/输出，检查唯一模拟源码及引用消失、原始日志仍保留。ChatShareTest/SharedPageSecurityTest/SessionReadIsolationTest回归。均使用临时工作区、H2内存库、脚本模型，没有生产部署或真实业务操作。`t3-t9-final.log`中本类3项通过，完整短测13项0失败；最终package全量结果见 Gate 2 对照报告。

自审范围：本任务后端文件；前端复制、刷新/缓存/晚到响应由T6/T7相应证据覆盖，未以本任务替代浏览器和真实模型验收。未引入通用脱敏框架或改写原始业务事实。
