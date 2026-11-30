import { useRef, useState } from "react";
import { FileArchive, X, AlertTriangle } from "lucide-react";

type Props = {
  busy: boolean;
  error: string;
  onClose: () => void;
  onConfirm: (file: File) => Promise<void>;
};

export function SkillImportModal({ busy, error, onClose, onConfirm }: Props) {
  const inputRef = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const [dragOver, setDragOver] = useState(false);
  const [localError, setLocalError] = useState("");

  function pick(next: File | null) {
    setLocalError("");
    if (!next) {
      setFile(null);
      return;
    }
    if (!next.name.toLowerCase().endsWith(".zip")) {
      setFile(null);
      setLocalError("请选择或拖入一个 ZIP 文件");
      return;
    }
    if (next.size > 10 * 1024 * 1024) {
      setFile(null);
      setLocalError("压缩包超过 10 MB，请重新选择");
      return;
    }
    setFile(next);
  }

  async function submit() {
    if (!file || busy) return;
    try {
      await onConfirm(file);
    } catch {
      /* 错误由父组件 error 展示 */
    }
  }

  const message = localError || error;
  const canSubmit = Boolean(file) && !busy;

  return (
    <div
      className="cap-modal-overlay skill-import-overlay"
      onMouseDown={(event) => {
        if (event.target === event.currentTarget && !busy) onClose();
      }}
    >
      <div
        className="cap-modal skill-import-modal"
        role="dialog"
        aria-modal="true"
        aria-label="导入 Skill 包"
      >
        <div className="cap-modal-head">
          <h2>导入 Skill 包</h2>
          <button
            type="button"
            aria-label="关闭弹窗"
            disabled={busy}
            onClick={onClose}
          >
            <X size={17} />
          </button>
        </div>

        <div
          role="button"
          tabIndex={busy ? -1 : 0}
          aria-label="选择 ZIP 文件"
          aria-disabled={busy}
          onKeyDown={(event) => {
            if (!busy && (event.key === "Enter" || event.key === " ")) {
              event.preventDefault();
              inputRef.current?.click();
            }
          }}
          className={`skill-import-drop${dragOver ? " over" : ""}${file ? " has-file" : ""}`}
          onDragOver={(event) => {
            event.preventDefault();
            setDragOver(true);
          }}
          onDragLeave={() => setDragOver(false)}
          onDrop={(event) => {
            event.preventDefault();
            setDragOver(false);
            if (busy) return;
            if (event.dataTransfer.files.length > 1) {
              setLocalError("请一次选择一个 ZIP 文件");
              return;
            }
            pick(event.dataTransfer.files?.[0] || null);
          }}
          onClick={() => !busy && inputRef.current?.click()}
        >
          <div className="skill-import-drop-icon">
            <FileArchive size={28} />
          </div>
          <strong>选择或拖入 Skill 压缩包</strong>
          <p>支持 ZIP，包内最多 100 个文件，解开后不超过 10 MB</p>
          <input
            ref={inputRef}
            type="file"
            accept=".zip,application/zip"
            aria-label="选择 ZIP 文件"
            hidden
            disabled={busy}
            onChange={(event) => {
              pick(event.target.files?.[0] || null);
              event.target.value = "";
            }}
          />
        </div>

        {file && (
          <div className="skill-import-file">
            <div>
              <strong>{file.name}</strong>
              <small>{formatSize(file.size)} · ZIP 文件</small>
            </div>
            <button
              type="button"
              className="admin-link"
              disabled={busy}
              onClick={() => pick(null)}
            >
              移除
            </button>
          </div>
        )}

        {message && (
          <div className="skill-import-error" role="alert">
            <AlertTriangle size={15} />
            <span>{message}</span>
          </div>
        )}

        <div className="cap-modal-actions">
          <button
            className="cap-secondary"
            type="button"
            disabled={busy}
            onClick={onClose}
          >
            取消
          </button>
          <button
            className="cap-primary"
            type="button"
            disabled={!canSubmit}
            onClick={() => void submit()}
          >
            {busy ? "导入中…" : "确定导入"}
          </button>
        </div>
      </div>
    </div>
  );
}

function formatSize(bytes: number) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(0)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}
