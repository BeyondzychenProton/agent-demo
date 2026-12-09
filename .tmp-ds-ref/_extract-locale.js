const fs = require("fs");
const s = fs.readFileSync("./.tmp-ds-ref/packages_client_ui-chat_src_client_locale.ts", "utf8");

function dump(needle, n = 15) {
  let idx = 0;
  let c = 0;
  console.log(`\n==== ${needle} ====`);
  while ((idx = s.indexOf(needle, idx)) >= 0 && c < n) {
    console.log(s.slice(Math.max(0, idx - 100), idx + 140).replace(/\n/g, " "));
    idx++;
    c++;
  }
}

dump("已完成");
dump("已访问");
dump("已调用");
dump("执行了");
dump("minuteUnit");
dump("took:");
dump("stepProcess");
dump("sharedPrefix");
dump("joinTwo");
dump("worked:");
dump("failed:");
dump("stopped:");
