export const choiceComponent = "ChoiceWithOther";

export interface ChoiceDraft {
  multiple: boolean;
  selected: string[];
  other: boolean;
  text: string;
}

/** 只在提交边界展开草稿。自填文本不作为对象键，也不冒充预设选项编码。 */
export function choiceAnswer(draft: ChoiceDraft) {
  const values = [...draft.selected];
  if (draft.other) {
    if (!draft.text.trim()) throw new Error("请填写其他内容");
    values.push("其他：" + draft.text.trim());
  }
  return draft.multiple ? values : values[0] ?? "";
}
