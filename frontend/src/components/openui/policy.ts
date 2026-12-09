import { tokenize, split, parseExpression, type ASTNode } from "@openuidev/lang-core";

export const resourceComponents = new Set(["Image", "ImageBlock", "ImageGallery", "ImageText", "ImageTextLarge", "VisualCardItem", "VisualCardBlock", "Modal"]);
export const safeComponents = new Set(("Card CardHeader Stack Tabs TabItem Accordion AccordionItem Steps StepsItem Carousel Separator TextContent Callout TextCallout InlineHeader Label TagBlock Tag Icon Text BoldText IconText Table Col BarChart LineChart AreaChart RadarChart HorizontalBarChart Series PieChart RadialChart SingleStackedBarChart Slice ScatterChart ScatterSeries Point Form FormControl TextArea Select SelectItem DatePicker Slider CheckBoxGroup CheckBoxItem RadioGroup RadioItem SwitchGroup SwitchItem ChipItem Chips OptionCard OptionCards Input Button Buttons IconButton EditableTable MarkDownRenderer CodeBlock EntityList ListBlock ListItem MetricIndicatorInline MetricIndicatorWithStrikethrough SnippetCardItem SnippetCardBlock OverviewCardItem OverviewCardBlock ContextCardItem ContextCardBlock CompositeCardItem CompositeCardBlock ToolResult MeetingForm MeetingResult").split(" "));
const forbiddenKeys = new Set(["__proto__", "prototype", "constructor"]);
const fieldComponents = new Set("Input TextArea Select DatePicker Slider CheckBoxGroup RadioGroup SwitchGroup Chips OptionCards EditableTable Form".split(" "));
// Fixed public prop positions in the installed official catalog; all rule-bearing controls share the same check.
const fieldRulesAt: Record<string, number> = { Input: 3, TextArea: 3, Select: 3, DatePicker: 2, Slider: 7,
  CheckBoxGroup: 2, RadioGroup: 3, Chips: 3, OptionCards: 3 };
const literal = (n: ASTNode): boolean => ["Str", "Num", "Bool", "Null"].includes(n.k);
const fail = (): never => { throw new Error("unsupported_or_over_budget"); };

/** Fixed admission rules only. All parsing, evaluation and state remain in the official runtime. */
export function checkProgram(source: string): { ok: boolean; fields: string[]; components: number } {
  try {
    if (source.length > 16000 || new TextEncoder().encode(source).length > 65536) fail();
    // Bound lexical nesting before invoking the recursive expression parser; strings are tokens.
    const tokens = tokenize(source);
    if (tokens.length > 12000) fail();
    let depth = 0;
    for (const t of tokens) {
      if ([1, 3, 5].includes(t.t) && ++depth > 32) fail();
      if ([2, 4, 6].includes(t.t) && --depth < 0) fail();
    }
    if (depth !== 0) fail();
    const declarations = split(tokens);
    if (declarations.length > 200) fail();
    const nodes = new Map<string, ASTNode>(), states = new Map<string, ASTNode>(), fields = new Set<string>();
    for (const d of declarations) {
      if (nodes.has(d.id) || forbiddenKeys.has(d.id)) fail();
      const ast = parseExpression(d.tokens); nodes.set(d.id, ast);
      if (d.id.startsWith("$")) { if (!literal(ast) || ast.k === "Null") fail(); states.set(d.id, ast); }
    }
    if (!nodes.has("root")) fail();
    // Numeric expressions have a small fixed depth, no derived aliases, strings, indexing or collections.
    const numeric = (n: ASTNode, level = 0): boolean => {
      if (level > 6) return false;
      if (n.k === "Num") return Number.isFinite(n.v) && Math.abs(n.v) <= 1_000_000;
      if (n.k === "StateRef") return states.get(n.n)?.k === "Num";
      if (n.k === "UnaryOp") return ["+", "-"].includes(n.op) && numeric(n.operand, level + 1);
      if (n.k === "BinOp") return ["+", "-", "*", "/", "%"].includes(n.op) && numeric(n.left, level + 1)
        && numeric(n.right, level + 1) && (!["/", "%"].includes(n.op) || n.right.k === "Num" && n.right.v !== 0);
      return n.k === "Comp" && ["Round", "Abs", "Floor", "Ceil"].includes(n.name) && n.args.length === 1 && numeric(n.args[0]!, level + 1);
    };
    const numberLiteral = (n: ASTNode | undefined): number | undefined => n?.k === "Num" ? n.v
      : n?.k === "UnaryOp" && ["+", "-"].includes(n.op) && n.operand.k === "Num"
        ? (n.op === "-" ? -1 : 1) * n.operand.v : undefined;
    let visited = 0, components = 0, series = 0;
    const walk = (n: ASTNode, path: Set<string>, level: number): void => {
      if (++visited > 2000 || level > 32) fail();
      switch (n.k) {
        case "Str": if (n.v.length > 8000) fail(); return;
        case "Num": if (!numeric(n)) fail(); return;
        case "Bool": case "Null": return;
        case "StateRef": if (!states.has(n.n)) fail(); return;
        case "Ref": {
          const target = nodes.get(n.n);
          // Scalar aliases are intentionally excluded, including all derived string growth chains.
          if (!target || !["Comp", "Arr", "Obj"].includes(target.k) || path.has(n.n)) fail();
          walk(target!, new Set([...path, n.n]), level + 1); return;
        }
        case "BinOp":
          if (!numeric(n) && !(n.op === "+" && n.left.k === "Str" && (numeric(n.right)
            || n.right.k === "StateRef" && states.get(n.right.n)?.k === "Bool"))) fail();
          walk(n.left, path, level + 1); walk(n.right, path, level + 1); return;
        case "UnaryOp": if (!numeric(n)) fail(); walk(n.operand, path, level + 1); return;
        case "Arr": if (n.els.length > 1000) fail(); n.els.forEach(x => walk(x, path, level + 1)); return;
        case "Obj":
          if (n.entries.length > 200) fail();
          for (const [key, value] of n.entries) {
            if (forbiddenKeys.has(key) || /^(src|href|url|image|bgImageSrc)$/i.test(key)) fail();
            if (key === "pattern" && !(value.k === "Str" && value.v === "^[0-9]*[05]$")) fail();
            walk(value, path, level + 1);
          } return;
        case "Comp": {
          if (++components > 500 || n.fn) fail();
          if (["Series", "ScatterSeries", "Slice"].includes(n.name) && ++series > 8) fail();
          if (["Round", "Abs", "Floor", "Ceil"].includes(n.name)) { if (!numeric(n)) fail(); }
          else if (n.name === "Action") {
            const steps = n.args[0];
            if (n.args.length !== 1 || steps?.k !== "Arr" || steps.els.length > 4
              || steps.els.some(x => x.k !== "Comp" || !["Set", "Reset", "ToAssistant"].includes(x.name))
              || steps.els.filter(x => x.k === "Comp" && x.name === "ToAssistant").length > 1) fail();
          } else if (n.name === "Set" || n.name === "Reset") {
            const target = n.args[0], value = n.args[1];
            if (target?.k !== "StateRef" || !states.has(target.n)) fail();
            if (n.name === "Reset") { if (n.args.length !== 1) fail(); }
            else {
              const initial = states.get((target as { n: string }).n)!;
              const increment = value?.k === "BinOp" && ["+", "-"].includes(value.op)
                && value.left.k === "StateRef" && value.left.n === (target as { n: string }).n && value.right.k === "Num";
              if (n.args.length !== 2 || !value || !(initial.k === "Num" ? value.k === "Num" || increment
                : literal(value) && value.k === initial.k && (value.k !== "Str" || initial.k === "Str" && value.v === initial.v))) fail();
            }
          } else if (n.name === "ToAssistant") {
            if (n.args[0]?.k !== "Str" || n.args.length > 2) fail();
          } else if (!safeComponents.has(n.name) && !resourceComponents.has(n.name)) fail();
          if (fieldComponents.has(n.name)) {
            const name = n.args[0];
            if (name?.k !== "Str" || !/^[A-Za-z][A-Za-z0-9_-]{0,63}$/.test(name.v)) fail();
            fields.add((name as { v: string }).v);
          }
          if (n.name === "Input") {
            if (n.args[2] && !(n.args[2].k === "Str" && ["text", "email", "number"].includes(n.args[2].v))) fail();
          }
          const rulesIndex = fieldRulesAt[n.name];
          if (rulesIndex !== undefined) {
            const argument = n.args[rulesIndex];
            const rules = argument?.k === "Ref" ? nodes.get(argument.n) : argument;
            if (rules?.k === "Obj") for (const [key, value] of rules.entries) {
              if (["minLength", "maxLength"].includes(key)) {
                const length = numberLiteral(value);
                if (length === undefined || !Number.isSafeInteger(length) || length < 0) fail();
              }
            }
          }
          // The installed Slider expands discrete ranges into options and dots before rendering.
          // Literal bounds prevent a short program or later state change from creating an unbounded collection.
          if (n.name === "Slider") {
            const variant = n.args[1], min = numberLiteral(n.args[2]), max = numberLiteral(n.args[3]);
            const step = n.args[4] === undefined ? 1 : numberLiteral(n.args[4]);
            if (variant?.k !== "Str" || !["continuous", "discrete"].includes(variant.v)
              || min === undefined || max === undefined || step === undefined || !Number.isFinite(step) || step <= 0 || min >= max) fail();
            if (variant.k === "Str" && variant.v === "discrete" && Math.floor((max! - min!) / Math.max(1, step!)) + 1 > 1000) fail();
            for (const value of [n.args[5], n.args[8]]) if (value !== undefined) {
              if (value.k !== "Arr" || value.els.length < 1 || value.els.length > 2) fail();
              if (value.k === "Arr") for (const item of value.els) {
                const number = numberLiteral(item);
                if (number === undefined || !Number.isFinite(number) || number < min! || number > max!) fail();
              }
            }
          }
          if (n.name === "Table" && n.args[0]?.k === "Arr" && n.args[0].els.length > 20) fail();
          if (n.name === "Col" && n.args[1]?.k === "Arr" && n.args[1].els.length > 100) fail();
          n.args.forEach(x => walk(x, path, level + 1)); return;
        }
        default: fail(); // Includes Each, Assign, member/index, ternary and runtime queries.
      }
    };
    // Check unused declarations too. Repeated references consume the same direct traversal budget.
    for (const [name, ast] of nodes) walk(ast, new Set([name]), 0);
    return { ok: true, fields: [...fields], components };
  } catch { return { ok: false, fields: [], components: 0 }; }
}
