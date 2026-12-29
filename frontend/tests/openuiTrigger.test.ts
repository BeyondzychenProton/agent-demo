import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { createHash } from "node:crypto";
import { sharedPrompt, governedPromptR6 } from "../src/components/openui/sharedCatalog.ts";
import { openUiBootstrap, structuredConditionsRule } from "../src/components/openui/triggerPolicy.ts";

const asset = (name: string) => readFileSync(new URL(`../../ag-ui/src/main/resources/openui/${name}`, import.meta.url), "utf8").replace(/\r\n/g, "\n");
const sha = (value: string) => createHash("sha256").update(value).digest("hex");

test("按需引导与已加载目录、inline共用跨业务表单优先规则和文字回退边界", () => {
  const bootstrap = openUiBootstrap();
  for (const prompt of [bootstrap, governedPromptR6(), sharedPrompt()]) {
    assert.ok(prompt.includes(structuredConditionsRule));
    assert.doesNotMatch(prompt, /会议预约|18楼|下午5点/);
  }
  assert.match(bootstrap, /先调用平台只读load_ui_catalog/);
  assert.match(bootstrap, /加载失败或无法生成受支持的表单时，直接用Markdown/);
  assert.match(bootstrap, /不循环重试/);
  assert.match(bootstrap, /不代表业务授权或成功/);
  assert.doesNotMatch(bootstrap + governedPromptR6(), /自主选择Markdown或Web UI|Markdown is still optional|是否使用UI由你按用户意图判断/);
  assert.ok(bootstrap.length <= 4000);
});

test("发布资产默认选择r6且旧目录r1-r5保持原始摘要", () => {
  const manifest = JSON.parse(asset("catalog-manifest.json"));
  assert.equal(manifest.catalogs[0].catalogRevision, "r6");
  assert.equal(asset("catalogs/chat-ui-v1/r6.txt"), governedPromptR6().trimEnd() + "\n");
  for (const prompt of [governedPromptR6(), sharedPrompt()]) {
    assert.match(prompt, /RadioGroup\(name: .*allowOther\?: boolean\)/);
    assert.match(prompt, /CheckBoxGroup\(name: .*allowOther\?: boolean\)/);
  }
  assert.equal(asset("chat-ui-bootstrap-v1.txt"), openUiBootstrap());
  assert.equal(manifest.bootstrapSha256, sha(openUiBootstrap()));
  const historical = {
    r1: "24c794590afeed65a164bea1b9f9a382e635c7e264678798600405f63037ac77",
    r2: "4c7f04ef03f6f0dd385c880ce8baecfe918b45b5a41a0960b03718450543de24",
    r3: "0b488c4c3c6e975d339412f6172567482a7683e580c3979db959c7a22a4109ef",
    r4: "e846e33fb61be75d9a5a0c1952a094b4ffd5f75fef28b589826090f174ec0baf",
    r5: "423d38a5cb89da68a92607ae58e540cac04ed4d7b1ea4eca65a05aa0f8cc482e",
  };
  for (const item of manifest.catalogs) {
    assert.equal(item.sha256, sha(asset(`catalogs/chat-ui-v1/${item.catalogRevision}.txt`)));
    if (item.catalogRevision in historical) assert.equal(item.sha256, historical[item.catalogRevision as keyof typeof historical]);
  }
});
