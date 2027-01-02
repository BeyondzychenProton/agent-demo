// 仅给字面量命名，跳过字符串中的示例。服务端再由官方解析树确认归属。
export function markNodes(source: string, legacy=false) {
  const messages: string[] = [], forms: string[] = [];
  const marked = source.replace(/(?:(\bForm|@ToAssistant)\s*\(\s*)?"(?:\\.|[^"\\])*"/g, (token, kind) => {
    if (!kind) return token;
    const offset = token.indexOf('"');
    const list = kind === "Form" ? forms : messages;
    const id = (kind === "Form" ? "form" : "send") + list.length;
    list.push(JSON.parse(token.slice(offset)));
    if (legacy && (kind!=="Form" || forms.indexOf(forms[forms.length-1]!)===forms.length-1)) return token;
    return token.slice(0, offset) + JSON.stringify(id);
  });
  return { marked, messages, forms };
}
