import { useEffect, useId, useRef } from "react";
import {
  parseStructuredRules, useFormName, useFormValidation, useGetFieldValue,
  useIsStreaming, useSetDefaultValue, useSetFieldValue,
} from "@openuidev/react-lang";
import { choiceComponent, type ChoiceDraft } from "./choiceDraft";

export interface ChoiceProps extends Record<string, unknown> {
  name: string;
  items: { props: { label: string; description?: string; name?: string; value?: string; defaultChecked?: boolean } }[];
  value?: string | Record<string, boolean>;
  defaultValue?: string;
  rules?: { required?: boolean; maxLength?: number };
}

/** 仅 allowOther 开启时使用。复用 OpenUI 的字段存储、校验及只读边界。 */
export function ChoiceWithOther({ props, multiple }: { props: ChoiceProps; multiple: boolean }) {
  const { name, rules } = props;
  const group = useId();
  const formName = useFormName();
  const validation = useFormValidation();
  const streaming = useIsStreaming();
  const getField = useGetFieldValue();
  const stored: ChoiceDraft | undefined = getField(formName, name);
  const setField = useSetFieldValue();
  const focusNext = useRef(false);
  const textInput = useRef<HTMLInputElement>(null);
  const options = (props.items ?? []).flatMap(item => {
    const option = item?.props;
    const key = multiple ? option?.name : option?.value;
    if (!key || !option.label) return [];
    const checked = multiple
      ? (typeof props.value === "object" ? props.value?.[key] : undefined) ?? option.defaultChecked
      : key === (props.value || props.defaultValue);
    return [{ ...option, key, checked }];
  });
  const initial: ChoiceDraft = {
    multiple, selected: options.filter(o => o.checked).map(o => o.key), other: false, text: "",
  };
  useSetDefaultValue({ formName, componentType: choiceComponent, name, existingValue: stored, defaultValue: initial });
  const draft = stored ?? initial;

  // 即使整题可选，勾选“其他”后也必须填写非空内容。隐藏的文字不参加校验。
  const fieldRules = parseStructuredRules(draft.other ? { ...rules, required: true } : rules);
  const answer = draft.other ? draft.text.trim() : multiple ? draft.selected : draft.selected[0];
  useEffect(() => {
    if (!validation || streaming) return;
    validation.registerField(name, fieldRules, () => answer);
    return () => validation.unregisterField(name);
  }, [validation, streaming, name, fieldRules, answer]);
  useEffect(() => {
    if (draft.other && focusNext.current) textInput.current?.focus();
    focusNext.current = false;
  }, [draft.other]);

  function update(change: Partial<ChoiceDraft>) {
    const next = { ...draft, ...change };
    setField(formName, choiceComponent, name, next);
    if (validation?.errors[name]) validation.clearFieldError(name);
  }
  const type = multiple ? "checkbox" : "radio";
  return <div className="openui-custom-choices" role={multiple ? "group" : "radiogroup"}>
    {options.map(({ key, label, description }) => (
      <label key={key}>
        <input type={type} name={group} disabled={streaming} checked={draft.selected.includes(key)}
          onChange={event => update(multiple
            ? { selected: event.target.checked ? [...draft.selected, key] : draft.selected.filter(x => x !== key) }
            : { selected: [key], other: false })} />
        <span>{label}{description && <small>{description}</small>}</span>
      </label>
    ))}
    <div className="openui-other-choice">
      <label>
        <input type={type} name={group} disabled={streaming} checked={draft.other}
          onChange={event => {
            focusNext.current = event.target.checked;
            update({ other: event.target.checked, selected: multiple ? draft.selected : [] });
          }} />
        <span>其他</span>
      </label>
      {draft.other && <input ref={textInput} className="openui-input" type="text" disabled={streaming}
        aria-label="其他内容" aria-required="true" placeholder="请输入其他内容" value={draft.text}
        maxLength={Math.min(2000, rules?.maxLength ?? 2000)} onChange={event => update({ text: event.target.value })} />}
    </div>
  </div>;
}
