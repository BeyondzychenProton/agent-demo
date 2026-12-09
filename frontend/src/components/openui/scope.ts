import { createContext } from "react";
import type { ViewItem } from "@/readmodel/threadStore";

export const OpenUiUser = createContext("");
export const OpenUiTheme = createContext<"light" | "dark">("light");
export const ScopeContext = createContext<{
  userId: string; entry: ViewItem; threadId: string; displayVersion?: string; readOnly: boolean; allowResults: boolean; send: (message: string) => Promise<void>;
} | null>(null);
