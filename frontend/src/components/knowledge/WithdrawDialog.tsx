import { useEffect, useState } from "react";
import { checkSource, draftOf, kb, message, uncertain, type Base } from "./api";
import { Modal } from "./common";
import { nameOf, type Choices } from "./options";

export function WithdrawDialog({ item, choices, close, done }: {
  item: Base; choices: Choices; close: () => void; done: (notice: string) => void;
}) {
  const [last, setLast] = useState<string[]>();
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [retry, setRetry] = useState(0);
  useEffect(() => {
    let current = true;
    setError("");
    kb.preview(item.id, { ...draftOf(item), skillIds: [] }).then(result => {
      if (current) setLast(result.lastUnbindSkillIds);
    }).catch(e => { if (current) setError(message(e)); });
    return () => { current = false; };
  }, [item, retry]);

  async function withdraw() {
    if (!last || busy) return;
    setBusy(true);
    let acknowledged = false;
    try {
      await kb.withdraw(item, last);
      acknowledged = true;
    } catch (e) {
      if (!uncertain(e)) {
        setError(message(e));
        setLast(undefined);
        setBusy(false);
        return;
      }
    }
    // 取消后主记录仍在数据库，按精确标识和来源标记核实，不能用当前列表少一行推断成功。
    const [list, source] = await Promise.all([
      kb.list(item.kbKey, "ALL", 1).catch(() => null),
      checkSource(item).catch(() => null),
    ]);
    if (list?.total === 0 && source?.adopted === false) done("已取消纳管，源库和文档已保留");
    else if (acknowledged) done("取消纳管已提交，最新状态未能完整核实，请刷新后检查。");
    else done("取消纳管结果尚未核实，请核对列表和来源目录。");
  }

  return <Modal title="取消纳管" close={close} busy={busy} small footer={<>
    <button className="cap-secondary" disabled={busy} onClick={close}>取消</button>
    <button className="cap-primary kb-danger" disabled={busy || !last} onClick={withdraw}>
      {busy ? "正在核实…" : "确认取消纳管"}
    </button>
  </>}>
    <strong>确认取消纳管「{item.name}」？</strong>
    <p>将清除该知识库在平台的检索授权和 Skill 绑定。RAGFlow 中的知识库与文档仍会保留。</p>
    {error ? <p role="alert">{error} <button className="kb-link" onClick={() => setRetry(n => n + 1)}>重新预览</button></p>
      : !last ? <p>正在核对解绑影响…</p> : last.length > 0 && <p className="kb-warning">
        解除最后绑定后，{last.map(id => nameOf(choices.skills, id)).join("、")} 将恢复普通检索范围。
      </p>}
  </Modal>;
}
