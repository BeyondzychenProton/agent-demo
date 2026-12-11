# T10 — 浏览器资源与故障治理实测

2026-12-11，审批基线0c9d8a9，T7实现97e1dba。补充T10的浏览器部分，存储/日志成本另见存储任务记录。

命令：`npx playwright test --config=playwright.htmlui.config.ts`；独立HTTPS loopback15473，临时自签、Chrome158.0.8127.108，仅202字节合成压力HTML，无业务数据/真实模型/MCP。4项首次资源回归原始输出`t10-browser.log`；补齐长正文矩阵后6项回归再次通过，见`t6-completion-browser.log`。最新测量字段与边界见`browser-resource-results.json`。

观察：每个内层收到主题后连续发送300条极大/极小尺寸消息；宿主仍只接受匹配frame/source/token的size、尺寸120–1200、100ms节流。4件可视化同时可见时只挂载2个外层frame；采20次requestAnimationFrame，宿主持续响应。5轮挂载/撤销后最终frame数0，读取总数7，未触发模型或MCP（测试装配无此服务）。主题变更本地计算值不重置；撤销与迟到授权响应不会重新挂载。

JavaScript `performance.memory.usedJSHeapSize`只是浏览器暴露的估计，没有主动GC，没有隔离到frame或测进程RSS；前后差异不可以解释为确定泄漏，也不能证明内存硬上限。测量不覆盖无限循环/不受限分配，有限消息样本通过不能证明恶意JS永远不拖垮主聊天。没有安全执行死循环后恢复的证据，**此项仍为Gate 2未完成**，不以关闭整个浏览器冒充组件恢复，也不增加复杂执行平台。生产HTML继续全关。

自审：可见帧槽在离屏/卸载释放并通知等待组件；listener、ResizeObserver、MutationObserver、timer及在途读取分别随挂载清理；源码无自动模型重跑、自动刷新死循环、正文持久前端缓存或绕过准入开关。完整正文富解析另限256KiB；超过仍分页纯文字。这些是应用预算，不是操作系统CPU/内存隔离。

尚缺：更大合法HTML、内存压力与不可响应frame受控恢复、跨进程资源指标、真实模型/目标可信HTTPS回归。保留期限未确认不得自动清理数据；本次测试没有连接或删除工作区历史数据。
