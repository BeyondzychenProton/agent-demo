import { Fragment, useContext, type ReactNode, type FormEvent } from "react";
import ReactMarkdown from "react-markdown";
import type { ComponentRenderProps, ElementNode } from "@openuidev/react-lang";
import { createSharedLibrary } from "./sharedCatalog";
import { ToolResult } from "./ToolResult";
import { createMeetingLibrary } from "./catalog";
import { MeetingForm, MeetingResult } from "./legacyMeeting";
import { ScopeContext } from "./scope";
import { resourceComponents } from "./policy";
import { DatePickerValidation } from "./DatePickerValidation";
import { ChoiceWithOther, type ChoiceProps } from "./ChoiceWithOther";
import { isWaitingComponent, omitWaitingStatus } from "@/components/chat/waitingStatus";

// Resource props may be consumed directly by a parent, without renderNode. Strip them there too.
function safeProps(value: unknown, depth = 0): unknown {
  if (depth > 32) return undefined;
  if (Array.isArray(value)) return value.map(x => safeProps(x, depth + 1));
  if (value && typeof value === "object") {
    if ("typeName" in value && resourceComponents.has(String(value.typeName))) return { ...value, typeName: "TextContent", props: { text: "该资源组件暂不支持，请参考文字说明。" } };
    return Object.fromEntries(Object.entries(value).filter(([key]) => !/^(src|href|url|image|bgImageSrc|__proto__|prototype|constructor)$/i.test(key))
      .map(([key, child]) => [key, safeProps(child, depth + 1)]));
  }
  return value;
}
const safeMarkdown = { img: () => null, a: ({ children }: { children?: ReactNode }) => <span>{children}</span> };
const controls = new Set("Form Input TextArea Select DatePicker Slider CheckBoxGroup RadioGroup SwitchGroup Chips OptionCards Button Buttons IconButton MeetingForm".split(" "));

// 参照 QwenPaw 的稳定语句身份适配：较早的前向引用到达时，不卸载已经填写的字段。
function renderStable(value: unknown, render: ComponentRenderProps["renderNode"]): ReactNode {
  if (!Array.isArray(value)) return render(value);
  const seen = new Map<string, number>();
  return value.map(child => {
    const node = child as ElementNode | null;
    const identity = node?.type === "element" ? `${node.statementId}:${node.typeName}` : typeof child;
    const occurrence = seen.get(identity) ?? 0; seen.set(identity, occurrence + 1);
    return <Fragment key={`${identity}:${occurrence}`}>{renderStable(child, render)}</Fragment>;
  });
}

const combined = createSharedLibrary(ToolResult).extend({ components: {
  add: Object.values(createMeetingLibrary(MeetingForm, MeetingResult).components),
} });
export const library = combined.extend({ components: { override: Object.values(combined.components).map(definition => {
  const Original = definition.component;
  function StableComponent(props: ComponentRenderProps) {
    const scope = useContext(ScopeContext);
    const fields = props.props && typeof props.props === "object" ? props.props as Record<string, unknown> : undefined;
    if (isWaitingComponent(definition.name, fields)) return null;
    let renderProps = props;
    if (definition.name === "MarkDownRenderer" && typeof fields?.textMarkdown === "string") {
      const textMarkdown = omitWaitingStatus(fields.textMarkdown);
      if (!textMarkdown.trim()) return null;
      renderProps = { ...props, props: { ...fields, textMarkdown } };
    }
    const shown = renderProps.props as Record<string, unknown>;
    if (resourceComponents.has(definition.name)) return <p>该资源组件暂不支持，请参考文字说明。</p>;
    if (["TextContent", "MarkDownRenderer"].includes(definition.name)) {
      const markdown = definition.name === "MarkDownRenderer"
        ? String(shown.textMarkdown ?? shown.text ?? "")
        : String(shown.text ?? shown.textMarkdown ?? "");
      return <ReactMarkdown skipHtml components={safeMarkdown}>{markdown}</ReactMarkdown>;
    }
    // No typical workflow requires spreadsheet editing; retain a bounded, inert text view.
    if (definition.name === "EditableTable") return <pre>{JSON.stringify(shown.rows ?? shown).slice(0, 32000)}</pre>;
    const sanitized = safeProps(renderProps.props) as ComponentRenderProps["props"];
    const original = <Original {...renderProps} props={sanitized} renderNode={value => renderStable(value, renderProps.renderNode)} />;
    const customChoice = (definition.name === "RadioGroup" || definition.name === "CheckBoxGroup") && shown.allowOther === true;
    const content = customChoice
      ? <ChoiceWithOther multiple={definition.name === "CheckBoxGroup"} props={sanitized as ChoiceProps} />
      : definition.name === "DatePicker" ? <DatePickerValidation>{original}</DatePickerValidation> : original;
    const limitInput = (event: FormEvent) => {
      const target = event.target;
      if (!(target instanceof HTMLInputElement || target instanceof HTMLTextAreaElement)) return;
      const rules = props.props.rules as { maxLength?: number; pattern?: string } | undefined;
      const max = Math.min(target instanceof HTMLTextAreaElement ? 8000 : 2000, rules?.maxLength ?? 8000);
      target.maxLength = max;
      const next = rules?.pattern === "^[0-9]*[05]$" ? target.value.replace(/\D/g, "").slice(0, 10) : target.value.slice(0, max);
      if (target.value !== next) target.value = next;
    };
    // 禁止历史表单发起动作，但只读结果的原生翻页仍可使用。
    return controls.has(definition.name) || props.props.action
      ? <fieldset className="openui-content" data-openui-component={definition.name} disabled={scope?.readOnly} onChangeCapture={limitInput}
          onKeyDownCapture={event => { if (scope?.readOnly && event.key !== "Tab") { event.preventDefault(); event.stopPropagation(); } }}
          onPointerDownCapture={event => { if (scope?.readOnly) { event.preventDefault(); event.stopPropagation(); } }}
          onClickCapture={event => { if (scope?.readOnly) { event.preventDefault(); event.stopPropagation(); } }}>{content}</fieldset> : content;
  }
  return { ...definition, component: StableComponent };
}) } });
