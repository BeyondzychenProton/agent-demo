# T6 补充：长正文、混排及实际版本切换

2026-12-11。基线0c9d8a9，续T6 3d216b1、T7 97e1dba。本记录补齐t6.md中尚未执行的浏览器范围，保留历史记录原验收事实。

完整正式原文被分块时，预览保持纯文字；用户显式“加载完整回答及可视化”后，按固定itemId/contentVersion顺序读取全部页，只有nextCursor=null才进入同一个ReactMarkdown/OpenUI/HTML renderer。取消/卸载/版本替换中断读取；重复游标、异常结构、错误响应不执行。完整交互解析预算256KiB，更大正文仍走已有分页纯文字阅读，避免把任意大正文送入富渲染。没有改变权威原文/存储/协议。

测试：`npx playwright test --config=playwright.htmlui.config.ts`，6/6通过，原始`t6-completion-browser.log`。实际TranscriptItem/AssistantAnswer路径覆盖HTML-only、过程/streaming/incomplete/预览/关闭资格、完成态、全量两页在中途暂停期间0产物读取，全部读取后1次；同AST Markdown/OpenUI/HTML混排；通过“下一个回答版本”实际选择变体后iframe卸载且产物读取0增量；原生script不执行；撤销期间晚到响应不挂载旧内容。T7计算器/主题/资源测试同批通过。

`npm run build`通过，原始`t6-completion-build.log`；已有chunk体积警告保留，未调整依赖或构建规则。

自审：FullAnswer只挂载在completed/full-read/original正式路径；变体切换卸载全量原文组件；渲染前去掉派生details.text使资格重新计算，读取全过程仍不触发生成工具。该结果是受控脚本样本的真实浏览器交互，不能替代真实模型产品链路和T12目标安全矩阵。
