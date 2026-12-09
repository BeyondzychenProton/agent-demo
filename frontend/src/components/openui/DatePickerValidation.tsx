import { useMemo, type ReactNode } from "react";
import { FormValidationContext, useFormValidation } from "@openuidev/react-lang";

// SDK 的 required 将没有可枚举属性的 Date 当作空对象；仅转换校验输入，保留日历的 Date 状态。
function validationValue(value: unknown): unknown {
  if (!(value instanceof Date)) return value;
  if (!Number.isFinite(value.getTime())) return undefined;
  return `${String(value.getFullYear()).padStart(4, "0")}-${String(value.getMonth() + 1).padStart(2, "0")}-${String(value.getDate()).padStart(2, "0")}`;
}

/** 通过 SDK 的公开上下文同时适配即时校验与整表提交校验，不修改共享校验规则。 */
export function DatePickerValidation({ children }: { children: ReactNode }) {
  const parent = useFormValidation();
  const adapted = useMemo(() => parent && ({
    ...parent,
    validateField: (name, value, rules) => parent.validateField(name, validationValue(value), rules),
    registerField: (name, rules, getValue) => parent.registerField(name, rules, () => validationValue(getValue())),
  } satisfies NonNullable<typeof parent>), [parent]);
  return <FormValidationContext.Provider value={adapted}>{children}</FormValidationContext.Provider>;
}
