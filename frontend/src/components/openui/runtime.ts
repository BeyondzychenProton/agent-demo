import { config } from "zod/v4/core";

config({ jitless: true });
// react-lang 1.0.0 的 web 入口会自动挂载开发浮层；宿主产品自行管理界面。
// 使用该固定版本 bootstrap 的幂等标记，阻止它在用户页面添加另一个 React 根。
if (typeof window !== "undefined") Reflect.set(globalThis, Symbol.for("openui.devtools.autoMount"), true);
