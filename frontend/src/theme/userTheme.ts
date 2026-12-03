import { useSyncExternalStore } from "react";

const STORAGE_KEY = "haizhuo.user-theme";
const CHANGE_EVENT = "user-theme-changed";
type UserTheme = "light" | "dark";

function currentTheme(): UserTheme {
  return document.documentElement.dataset.userTheme === "dark" ? "dark" : "light";
}

function subscribe(onChange: () => void) {
  const sync = (event: StorageEvent) => {
    if (event.key !== STORAGE_KEY && event.key !== null) return;
    document.documentElement.dataset.userTheme = event.newValue === "dark" ? "dark" : "light";
    onChange();
  };
  window.addEventListener(CHANGE_EVENT, onChange);
  window.addEventListener("storage", sync);
  return () => { window.removeEventListener(CHANGE_EVENT, onChange); window.removeEventListener("storage", sync); };
}

/** 仅保存当前浏览器的界面偏好，不影响认证或会话数据。 */
export function useUserTheme() {
  const theme = useSyncExternalStore(subscribe, currentTheme, () => "light" as const);
  const toggleTheme = () => {
    const next = currentTheme() === "dark" ? "light" : "dark";
    document.documentElement.dataset.userTheme = next;
    try { localStorage.setItem(STORAGE_KEY, next); } catch { /* 禁用存储时仍允许本页切换。 */ }
    window.dispatchEvent(new Event(CHANGE_EVENT));
  };
  return { theme, toggleTheme };
}
