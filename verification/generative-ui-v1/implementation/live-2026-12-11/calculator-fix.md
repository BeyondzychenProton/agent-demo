# 真实计算器输出失败修复

2026-12-11，修复前基线21fe007。问题不是HTML执行：HTML能力仍关闭，本次沿OpenUI目录链修复。

## 复现与根因

原始失败回答见model-facts.json，原样程序夹具在frontend/tests/fixtures/calculator-missing-at.openui。实际UiBlock调用的checkProgram与官方createStreamingParser均拒绝；最小样本为`root=TextContent("总价：" + Round(12.5*8))`，官方解析器报告未解析引用Round。完整原样程序还报告TextContent参数过多，来自未识别函数表达式后的参数错位。

同一程序只将Round(改为@Round(，原安全校验通过、官方解析errors/unresolved均为空。@Abs/@Floor/@Ceil同样需要@。当前r4的额外规则写成“Round/Abs/Floor/Ceil”，并关闭了通用builtinFunctions提示区，因此目录主动宣传了不符合锁定lang-core 1.0.0语法的写法。

先运行新增openuiCalculator.test.ts：真实样本定位测试通过、活动目录语法测试失败（1 pass/1 fail），再修目录后变绿。未放松checkProgram、未自动改写模型程序或吞掉解析错误。

## 改动

新增governedPromptR5与生成资产r5.txt：数值函数明确为@Round/@Abs/@Floor/@Ceil，单有界数值参数，提供完整本地预算例子。manifest将r5置为新轮次首选，r1–r4正文及哈希原样保留，重试/恢复仍固定原已接受目录。只更新生成来源并运行npm run openui:prompt，不直接改旧资产。

## 验证

- 前端npm test：124 passed，0失败；calculator-frontend.log。
- npm run build（含openui:check、tsc）：通过；calculator-build.log。
- Maven OpenUiCatalogTest,OpenUiCatalogRecoveryTest,OpenUiTurnTest：18 passed，0失败；calculator-java.log。
- 独立脚本后端/H2浏览器回归：真实原样样本先验证错误不可执行，只改@后验证100→104→117→100，及原采购测算，共2 passed；calculator-browser.log。本地按钮不提交模型请求。
- 增补r4固定摘要后定向单测复验见calculator-regression.log。

## 当前页面真实模型复验

在用户已登录的localhost:5173页面，以原需求发起新轮次“V1修复复验C”，没有向模型提供固定程序。真实deepseek-v4.1-flash-1017输出可操作预算计算器。初始12.5×8=100，点击单价+0.5后13×8=104，再点数量+1后13×9=117，重置回100。页面已保留这一可用计算器。

只读本次会话SessionLog白名单取证见calculator-live-fix.json：新轮次已接受r5且实际loaded收据hash为423d38a5cb89da68a92607ae58e540cac04ed4d7b1ea4eca65a05aa0f8cc482e；一次load_ui_catalog、两次模型请求、一个用户消息与completed输出。按钮交互后未新增request/prepared/tool/requested/user消息，只保留正常step/end、turn/completed、run/end收尾。

旧失败回答/原始证据未改写；应使用新轮次加载r5，不把旧轮次已固定的r4静默替换。已接受旧轮次仍可能重现旧提示缺陷，这是保持目录恢复契约的边界。目录修正不保证任意模型输出永远合法，原失败关闭继续保留。

## 自审与范围

HTML门禁、模型/Skill/MCP/HITL权限及renderer均未修改；未预约/取消真实业务、未重启用户服务、未部署。Maven资源同步到现有target/classes后，新请求动态读取manifest；实际r5收据已验证，不只依据源码推断生效。旧目录固定摘要及安全拒绝断言均保留，临时诊断脚本已删除。Git保留原六处无关工作区内容。修复不替代HTML Gate2/Gate3验收。
