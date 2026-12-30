import { createContext, createElement, useEffect, useState, type ReactNode } from "react";
import { apiFetch } from "@/auth/api";
import { clearResultReads } from "./resultReads";
import { clearArtifactReads } from "../htmlui/artifactReads";

export interface HtmlUiCapabilities { version: string; generationEnabled: boolean; renderEnabled: boolean; policyRevision: string }
export interface UiCapabilities { specialists?: boolean; files?: { uploadEnabled: boolean; downloadEnabled: boolean; inputFormats: string[]; outputFormats: string[] }; htmlUi?: HtmlUiCapabilities; uiVersion?: string; generationEnabled: boolean; generationMode: string;
  renderEnabled: boolean; interactionEnabled: boolean; openUrlEnabled: boolean; policyRevision: string }
const disabled: UiCapabilities = { generationEnabled: false, generationMode: "inline", renderEnabled: false,
  interactionEnabled: false, openUrlEnabled: false, policyRevision: "unavailable" };
export const UiCapabilitiesContext = createContext(disabled);
let declaration: { uiVersion?: string; uiChannel?: string; htmlUiVersion?: string } = {};
export function currentUiDeclaration() { return { ...declaration }; }
export function clearUiCapabilities() { declaration = {}; clearResultReads(); clearArtifactReads(); }
export function UiCapabilitiesProvider({ userId, channel, children }: { userId: string; channel: string; children: ReactNode }) {
  const [value, setValue] = useState(disabled);
  useEffect(() => {
    let active = true, request = 0;
    const controller = new AbortController();
    setValue(disabled); clearUiCapabilities();
    const refresh = async () => {
      const seq = ++request;
      try {
        const response = await apiFetch(`/api/chat/ui-capabilities?channel=${encodeURIComponent(channel)}`, { signal: controller.signal });
        if (!response.ok) throw new Error("unavailable");
        const next = await response.json() as UiCapabilities;
        if (!active || seq !== request) return;
        const render = next.renderEnabled === true;
        const formats = (list: unknown, allowed: string[]) => Array.isArray(list)
          ? allowed.filter(format => list.includes(format)) : ["xlsx"];
        const files = channel === "web-pc" ? { uploadEnabled: next.files?.uploadEnabled === true,
          downloadEnabled: next.files?.downloadEnabled === true,
          inputFormats: formats(next.files?.inputFormats, ["xlsx", "csv", "docx", "pdf", "txt", "md"]),
          outputFormats: formats(next.files?.outputFormats, ["xlsx", "csv", "docx", "txt", "md", "html"]) } : undefined;
        const caps = { ...next, files, renderEnabled: render, interactionEnabled: render && next.interactionEnabled === true, openUrlEnabled: false };
        declaration = { uiVersion: render && next.generationEnabled === true ? next.uiVersion : undefined, uiChannel: channel, htmlUiVersion: next.htmlUi?.generationEnabled === true && next.htmlUi?.renderEnabled === true ? next.htmlUi.version : undefined };
        if (!render) clearResultReads();
        if (next.htmlUi?.renderEnabled !== true) clearArtifactReads();
        setValue(caps);
      } catch { if (active && seq === request) { setValue(disabled); clearUiCapabilities(); } }
    };
    const visible = () => { if (document.visibilityState === "visible") void refresh(); };
    void refresh();
    const timer = setInterval(visible, 30000);
    window.addEventListener("focus", visible); document.addEventListener("visibilitychange", visible);
    return () => { active = false; controller.abort(); clearInterval(timer); clearUiCapabilities();
      window.removeEventListener("focus", visible); document.removeEventListener("visibilitychange", visible); };
  }, [userId, channel]);
  return createElement(UiCapabilitiesContext.Provider, { value }, children);
}
