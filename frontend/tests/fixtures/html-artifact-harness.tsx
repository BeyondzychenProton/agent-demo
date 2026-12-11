import React from "react";
import { createRoot } from "react-dom/client";
import { TranscriptItem } from "../../src/components/WindowedTranscript";
import { UiCapabilitiesContext } from "../../src/components/openui/capabilities";
import { OpenUiUser } from "../../src/components/openui/scope";
import type { ViewItem } from "../../src/readmodel/threadStore";
import type { UiCapabilities } from "../../src/components/openui/capabilities";
import { AnswerActionsProvider } from "../../src/components/chat/AnswerActions";
const root = createRoot(document.getElementById("fixture")!);
const id = "0123456789abcdef0123456789abcdef";
const base: ViewItem = { itemId: "answer", orderKey: 1, contentVersion: 1, details: {}, item: { kind: "message", messageId: "answer", turnId: "turn", runId: "run", role: "assistant", purpose: "final", completion: "completed", text: `::html-artifact{id="${id}"}` } };
// Explicit test-only capability injection, excluded from the src/ production graph.
(window as any).showArtifact = (overrides: any = {}) => {
  const entry = { ...base, ...overrides.entry, item: { ...base.item, ...overrides.item } } as ViewItem;
  const caps: UiCapabilities = { generationEnabled: false, generationMode: "inline", renderEnabled: overrides.openUi === true, interactionEnabled: false, openUrlEnabled: false, policyRevision: "test", htmlUi: { version: "html-ui-v1", generationEnabled: true, renderEnabled: overrides.enabled !== false, policyRevision: "test" } };
  const content = <TranscriptItem key={overrides.key ?? "one"} entry={entry} threadId="test-session" onChanged={async () => {}} inProcess={overrides.inProcess} />;
  root.render(<UiCapabilitiesContext.Provider value={caps}><OpenUiUser.Provider value="test-user">{location.search.includes("actions") ? <AnswerActionsProvider threadId="test-session" messageIds={["answer"]}>{content}</AnswerActionsProvider> : content}</OpenUiUser.Provider></UiCapabilitiesContext.Provider>);
};
(window as any).showArtifact(location.search.includes("preview") ? { entry: { details: { text: { bytes: 1000, encoding: "text" } } } } : {});
