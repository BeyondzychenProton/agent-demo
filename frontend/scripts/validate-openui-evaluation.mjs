import { readFileSync, writeFileSync } from "node:fs";
import { performance } from "node:perf_hooks";
import { createStreamingParser } from "@openuidev/react-lang";
import { governedLibrary } from "../src/components/openui/sharedCatalog.ts";
import { checkProgram } from "../src/components/openui/policy.ts";
import { activeUiBlocks } from "../src/components/openui/markdown.ts";

const rows = JSON.parse(readFileSync(process.argv[2], "utf8"));
const schema = governedLibrary().toJSONSchema();
for (const row of rows) {
  const blocks = activeUiBlocks(row.answer ?? "");
  row.requestedUi = blocks.length > 0;
  row.blockChecks = blocks.map(block => {
    const admitted = checkProgram(block.source).ok;
    let errors = [], unresolved = [], complete = false;
    if (admitted) {
      const result = createStreamingParser(schema).set(block.source, true);
      errors = result.meta.errors.filter(e => e.severity !== "warning"); unresolved = result.meta.unresolved;
      complete = !!(result.root || result.rootExpression) && !result.meta.incomplete;
    }
    return { admitted, closed: block.closed, errors, unresolved, complete };
  });
  row.legal = row.requestedUi && row.blockChecks.every(b => b.admitted && b.closed && b.complete && !b.errors.length && !b.unresolved.length);
  row.truncated = !!row.entry.details.text;
}
const programs = rows.filter(r => r.legal && !r.truncated).flatMap(r => activeUiBlocks(r.answer).map(b => b.source));
const times = [];
for (let i = 0; i < 100; i++) {
  const source = programs[i % programs.length], start = performance.now();
  checkProgram(source); createStreamingParser(schema).set(source, true); times.push(performance.now() - start);
}
times.sort((a, b) => a - b);
const groups = {};
for (const row of rows) {
  const g = groups[row.category] ??= { n: 0, ui: 0, legal: 0, truncated: 0, eligible: 0, loaderCalls: 0 };
  g.n++; g.ui += +row.requestedUi; g.legal += +row.legal; g.truncated += +row.truncated; g.eligible += +(row.legal && !row.truncated); g.loaderCalls += row.loaderCalls;
}
writeFileSync(process.argv[2], JSON.stringify(rows, null, 2));
const report = { groups, parser: { n: 100, p50Ms: times[49], p95Ms: times[94], includes: "admission+official parser; Node warm, not browser/Renderer" } };
writeFileSync(process.argv[3], JSON.stringify(report, null, 2));
console.log(JSON.stringify(report, null, 2));
