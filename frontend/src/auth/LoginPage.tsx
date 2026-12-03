import { type FormEvent, useEffect, useRef, useState } from "react";
import { AlertCircle, Eye, EyeOff, LoaderCircle, RefreshCw } from "lucide-react";
import { fetchCaptcha, login, type AuthUser, type LoginCaptcha } from "@/auth/api";
import "./login.css";

export function LoginPage({ onSuccess }: { onSuccess: (user: AuthUser) => void }) {
  const [phone, setPhone] = useState("");
  const [password, setPassword] = useState("");
  const [visible, setVisible] = useState(false);
  const [rememberMe, setRememberMe] = useState(false);
  const [captcha, setCaptcha] = useState<LoginCaptcha>();
  const [code, setCode] = useState("");
  const [captchaError, setCaptchaError] = useState("");
  const [captchaLoading, setCaptchaLoading] = useState(true);
  const [error, setError] = useState("");
  const [pending, setPending] = useState(false);
  const submitting = useRef(false);
  const captchaInput = useRef<HTMLInputElement>(null);

  useEffect(() => {
    const controller = new AbortController();
    void fetchCaptcha(undefined, controller.signal).then(setCaptcha).catch(err => {
      if (!controller.signal.aborted) setCaptchaError(err instanceof Error ? err.message : "验证码加载失败，请重试");
    }).finally(() => { if (!controller.signal.aborted) setCaptchaLoading(false); });
    return () => controller.abort();
  }, []);

  const refreshCaptcha = async () => {
    setCaptchaLoading(true); setCaptchaError(""); setCode("");
    const previousId = captcha?.id;
    setCaptcha(undefined);
    try { setCaptcha(await fetchCaptcha(previousId)); }
    catch (err) { setCaptchaError(err instanceof Error ? err.message : "验证码加载失败，请重试"); }
    finally { setCaptchaLoading(false); }
  };

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (submitting.current || !captcha || captchaLoading) return;
    submitting.current = true; setPending(true); setError("");
    try {
      onSuccess(await login(phone.trim(), password, captcha.id, code.trim(), rememberMe));
    } catch (err) {
      setError(err instanceof Error ? err.message : "登录失败，请重试");
      await refreshCaptcha();
      captchaInput.current?.focus();
    } finally {
      submitting.current = false; setPending(false);
    }
  };

  return (
    <main className="login-screen">
      <div className="login-decoration login-decoration-blue" aria-hidden="true" />
      <div className="login-decoration login-decoration-mint" aria-hidden="true" />
      <section className="login-content" aria-labelledby="login-title">
        <header className="login-brand">
          <span className="chat-brand-logo"><img src="/brand/dolphin-source.png" alt="海豚 Logo" /></span>
          <div><h1 id="login-title">海豚</h1><p>SHSETS AI WORKBENCH</p></div>
        </header>
        <form onSubmit={event => void submit(event)} className="login-card" aria-label="账号登录" aria-busy={pending}>
          <h2>欢迎登录</h2>
          <p className="login-description">登录海卓大脑，开启智能工作</p>
          <label className="login-field" htmlFor="login-phone">账号</label>
          <input id="login-phone" name="phone" type="tel" inputMode="tel" autoComplete="username"
            placeholder="请输入手机号" value={phone} onChange={event => setPhone(event.target.value)}
            required maxLength={32} readOnly={pending} aria-describedby={error ? "login-error" : undefined} />
          <label className="login-field" htmlFor="login-password">登录密码</label>
          <div className="login-password">
            <input id="login-password" name="password" type={visible ? "text" : "password"} autoComplete="current-password"
              placeholder="请输入密码" value={password} onChange={event => setPassword(event.target.value)} required readOnly={pending} />
            <button type="button" onClick={() => setVisible(value => !value)} aria-label={visible ? "隐藏密码" : "显示密码"} aria-pressed={visible}>
              {visible ? <EyeOff size={18} aria-hidden /> : <Eye size={18} aria-hidden />}
            </button>
          </div>
          <label className="login-field" htmlFor="login-captcha">验证码</label>
          <div className="login-captcha-row">
            <input ref={captchaInput} id="login-captcha" name="captcha" autoComplete="off" spellCheck={false} maxLength={5}
              placeholder="请输入验证码" value={code} onChange={event => setCode(event.target.value)} required readOnly={pending}
              aria-describedby={captchaError ? "captcha-error" : "captcha-help"} />
            <button type="button" className="login-captcha-image" disabled={pending || captchaLoading}
              onClick={() => void refreshCaptcha()} aria-label="刷新验证码" title="点击更换验证码">
              {captchaLoading ? <LoaderCircle size={20} className="login-spinner" aria-hidden /> : captcha
                ? <img src={captcha.image} alt="登录验证码" width={160} height={48} />
                : <><RefreshCw size={16} aria-hidden />重新加载</>}
            </button>
          </div>
          {captchaError ? <p id="captcha-error" className="login-error" role="alert">{captchaError}</p>
            : <p id="captcha-help" className="login-help">看不清？点击图片换一张 · 2 分钟内有效</p>}
          <label className="login-remember"><input type="checkbox" checked={rememberMe} disabled={pending}
            onChange={event => setRememberMe(event.target.checked)} />记住我<span>7 天内保持登录</span></label>
          {error && <p id="login-error" className="login-error" role="alert"><AlertCircle size={16} aria-hidden />{error}</p>}
          <button type="submit" className="login-submit" disabled={pending || captchaLoading || !captcha}>
            {pending && <LoaderCircle size={18} className="login-spinner" aria-hidden />}{pending ? "登录中…" : "登录"}
          </button>
        </form>
        <p className="login-footer">请遵守企业信息安全与使用规范</p>
      </section>
    </main>
  );
}
