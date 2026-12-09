import { Fragment, useContext, type ReactNode } from "react";
import type { ComponentRenderProps, ElementNode } from "@openuidev/react-lang";
import { createSharedLibrary } from "./sharedCatalog";
import { ToolResult } from "./ToolResult";
import { createMeetingLibrary } from "./catalog";
import { MeetingForm, MeetingResult } from "./legacyMeeting";
import { ScopeContext } from "./scope";
import { isWaitingComponent, omitWaitingStatus } from "@/components/chat/waitingStatus";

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
    const fields = props.props && typeof props.props === "object" ? props.props as Record<string, unknown> : undefined;
    if (isWaitingComponent(definition.name, fields)) return null;
    let renderProps = props;
    if (definition.name === "MarkDownRenderer" && typeof fields?.textMarkdown === "string") {
      const textMarkdown = omitWaitingStatus(fields.textMarkdown);
      if (!textMarkdown.trim()) return null;
      renderProps = { ...props, props: { ...fields, textMarkdown } };
    }
    const scope = useContext(ScopeContext);
    const content = <Original {...renderProps} renderNode={value => renderStable(value, renderProps.renderNode)} />;
    // 禁止历史表单发起动作，但只读结果的原生翻页仍可使用。
    return definition.name === "Form" || definition.name === "Button"
      ? <fieldset className="openui-content" disabled={scope?.readOnly}>{content}</fieldset> : content;
  }
  return { ...definition, component: StableComponent };
}) } });
