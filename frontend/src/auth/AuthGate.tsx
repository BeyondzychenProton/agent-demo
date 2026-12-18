import { clearUiCapabilities } from "@/components/openui/capabilities";
import { clearThreadStores, setThreadOwner } from "@/readmodel/threadStore";
import { ReactNode, useCallback, useEffect, useRef, useState } from "react";
import { AuthExpiredError, fetchMe, logout, type AuthUser } from "@/auth/api";
import { LoginPage } from "@/auth/LoginPage";
import { RequiredPasswordChange } from "@/auth/ChangePasswordButton";
import { clearUiDrafts } from "@/components/openui/drafts";

type AuthState =
  | { status: "loading" }
  | { status: "anonymous" }
  | { status: "authenticated"; user: AuthUser };

export function AuthGate({ children, demoLogin }: {
  children: (user: AuthUser, onLogout: () => void) => ReactNode;
  demoLogin?: Promise<AuthUser | null>;
}) {
  const [state, setState] = useState<AuthState>({ status: "loading" });
  const [logoutError, setLogoutError] = useState("");

  const authGeneration = useRef(0);
  const refresh = useCallback(async () => {
    const generation = ++authGeneration.current;
    try {
      const user = await (demoLogin ?? fetchMe());
      if (authGeneration.current !== generation) return;
      try {
        const prior = sessionStorage.getItem("session-chat.openui-user");
        if (prior !== String(user?.userId ?? "")) { clearUiDrafts(); clearUiCapabilities(); clearThreadStores(); }
        sessionStorage.setItem("session-chat.openui-user", String(user?.userId ?? ""));
      } catch { clearUiDrafts(); clearUiCapabilities(); clearThreadStores(); /* 草稿存储不可用不影响已登录身份。 */ }
      setThreadOwner(user?.userId);
      setState(user ? { status: "authenticated", user } : { status: "anonymous" });
    } catch {
      if (authGeneration.current !== generation) return;
      clearUiDrafts(); clearUiCapabilities(); clearThreadStores();
      setState({ status: "anonymous" });
    }
  }, [demoLogin]);

  useEffect(() => {
    void refresh();
    return () => { authGeneration.current++; };
  }, [refresh]);

  useEffect(() => {
    const onUnhandled = (event: PromiseRejectionEvent) => {
      if (event.reason instanceof AuthExpiredError) {
        authGeneration.current++;
        clearUiDrafts(); clearUiCapabilities(); clearThreadStores();
        setState({ status: "anonymous" });
      }
    };
    window.addEventListener("unhandledrejection", onUnhandled);
    return () => window.removeEventListener("unhandledrejection", onUnhandled);
  }, []);

  const onLogout = async () => {
    setLogoutError("");
    try {
      await logout();
      authGeneration.current++;
      clearUiDrafts(); clearUiCapabilities(); clearThreadStores();
      sessionStorage.removeItem("session-chat.active-thread");
      setState({ status: "anonymous" });
    } catch (error) {
      setLogoutError(error instanceof Error ? error.message : "退出登录失败，请重试");
    }
  };

  if (state.status === "loading") {
    return <main className="auth-screen flex min-h-screen items-center justify-center text-sm text-muted-foreground">正在检查登录状态…</main>;
  }
  if (state.status === "anonymous") {
    if (demoLogin) return (
      <main className="grid min-h-screen place-content-center gap-4 p-6 text-center">
        <p>请从满天星演示入口打开海卓大脑。</p>
        <a className="rounded-lg bg-primary px-4 py-3 text-primary-foreground" href="/__h5-demo">打开演示</a>
      </main>
    );
    return <LoginPage onSuccess={(user) => {
      setThreadOwner(user.userId);
      try { sessionStorage.setItem("session-chat.openui-user", String(user.userId)); } catch { /* 仅本页 */ }
      setState({ status: "authenticated", user });
    }} />;
  }
  if (state.user.mustChangePassword) {
    return <RequiredPasswordChange onComplete={refresh} onLogout={() => void onLogout()} />;
  }
  return <>{logoutError && <div role="alert" className="auth-notice fixed top-4 left-1/2 z-[250] -translate-x-1/2 rounded-xl border border-border bg-card px-5 py-3 text-sm text-destructive shadow-lg">
    {logoutError}<button type="button" className="ml-4" onClick={() => setLogoutError("")}>关闭</button>
  </div>}{children(state.user, () => void onLogout())}</>;
}
