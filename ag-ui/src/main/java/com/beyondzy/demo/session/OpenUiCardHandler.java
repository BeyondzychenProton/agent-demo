package com.beyondzy.demo.session;

import static com.beyondzy.demo.readmodel.ReadModelStore.*;
import com.beyondzy.demo.web.chat.req.CardResponseRequest;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

final class OpenUiCardHandler implements BusinessCardHandler {
    record Field(String name,String label,String kind,List<String> options,Map<String,Object> rules,boolean allowOther,String mode) {}
    record Action(String id,String label,String message,boolean purchase) {}
    record Node(String node,int start,String digest,List<Field> fields,List<Action> actions,String kind) {}
    record Parsed(List<Node> cards) {}
    record Ui(String channel,String catalog,String original,Node node) {}

    // 进程只接收原回答，不传用户提交。无解析环境、超限或解析失败时不授权。
    static List<Node> parse(String text,String catalog) {
        if (text.length()>512000) return List.of();
        String relative="frontend/scripts/parse-cards.mjs";
        var script=Path.of(System.getProperty("chat.openui.parser",Files.isRegularFile(Path.of(relative))?relative:"../"+relative)).toAbsolutePath();
        if (!Files.isRegularFile(script)) return List.of();
        try {
            var builder=new ProcessBuilder("node","--max-old-space-size=128","--experimental-strip-types",script.toString());
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            builder.environment().keySet().removeIf(k->!Set.of("PATH","SYSTEMROOT","TEMP","TMP").contains(k.toUpperCase(Locale.ROOT)));
            var process=builder.start();
            try (var executor=Executors.newVirtualThreadPerTaskExecutor()) {
                var job=executor.submit(()->{
                    try (var stream=process.getOutputStream()) {
                        stream.write(json(Map.of("text",text,"catalog",catalog)).getBytes(StandardCharsets.UTF_8));
                    }
                    var output=process.getInputStream().readNBytes(524289);
                    if (output.length>524288 || process.waitFor()!=0) throw new IllegalStateException();
                    return decode(new String(output,StandardCharsets.UTF_8),Parsed.class).cards();
                });
                try { return job.get(5,TimeUnit.SECONDS); }
                finally { process.destroyForcibly(); }
            }
        } catch (TimeoutException timeout) {
            // 临时繁忙不能永久越过该来源，交给既有登记任务重试。
            throw new IllegalStateException("OpenUI 解析超时");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("OpenUI 解析中断");
        } catch (Exception unavailable) {
            System.getLogger(OpenUiCardHandler.class.getName()).log(System.Logger.Level.WARNING,"OpenUI 解析不可用，保持只读");
        }
        return List.of();
    }

    private static void check(boolean valid) {
        if (!valid) throw new IllegalArgumentException("请核对原表单、字段范围及操作");
    }
    private static int limit(Field f,String key,int fallback) {
        return f.rules.get(key) instanceof Number n?n.intValue():fallback;
    }
    private static void validateField(Field f,Object v) {
        boolean empty=v==null || v instanceof String str && str.isBlank() || v instanceof List<?> list && list.isEmpty();
        if (empty) {
            check(!Boolean.TRUE.equals(f.rules.get("required")) && (!(v instanceof List<?>) || Set.of("CheckBoxGroup","Chips").contains(f.kind)));
            return;
        }
        if ("Slider".equals(f.kind)) {
            check(v instanceof List<?> list && list.size()==("range".equals(f.mode)?2:1));
            int min=limit(f,"min",0),max=limit(f,"max",100),step=limit(f,"step",1);
            int previous=min;
            for (var value:(List<?>)v) {
                check(value instanceof Integer n && n>=previous && n<=max && ((long)n-min)%step==0);
                previous=(int)value;
            }
            return;
        }
        if (!f.options.isEmpty()) {
            boolean multiple="CheckBoxGroup".equals(f.kind) || "Chips".equals(f.kind);
            check(multiple==(v instanceof List<?>));
            var items=multiple?(List<?>)v:List.of(v);
            if ("single".equals(f.mode)) check(items.size()<=1);
            check(new HashSet<>(items).size()==items.size());
            int other=0;
            for (var item:items) {
                if (item instanceof String str && f.options.contains(str)) continue;
                check(f.allowOther && item instanceof String str && str.startsWith("其他：") && !str.substring(3).isBlank()
                        && str.length()<=1003 && ++other==1);
            }
            return;
        }
        if ("DatePicker".equals(f.kind)) {
            if ("range".equals(f.mode)) {
                check(v instanceof Map<?,?> m && m.keySet().equals(Set.of("from","to")));
                var range=(Map<?,?>)v;
                check(!LocalDate.parse(range.get("from").toString()).isAfter(LocalDate.parse(range.get("to").toString())));
            } else LocalDate.parse(v.toString());
            return;
        }
        check(v instanceof String || "number".equals(f.kind) && v instanceof Number);
        String str=v.toString();
        check(str.length()<=Math.min("TextArea".equals(f.kind)?8000:2000,limit(f,"maxLength",8000))
                && str.length()>=limit(f,"minLength",0));
        if (f.rules.containsKey("pattern")) check(str.matches("[0-9]*[05]"));
        if ("number".equals(f.kind)) {
            double n=Double.parseDouble(str);
            check(Double.isFinite(n) && n>=limit(f,"min",Integer.MIN_VALUE) && n<=limit(f,"max",Integer.MAX_VALUE));
        }
    }

    private static void meeting(Map<String,Object> v) {
        check(v.keySet().equals(Set.of("subject","participants","startTime","endTime","floor","durationMinutes","note","includeOrganizer")));
        for (var e:v.entrySet()) check(e.getKey().equals("includeOrganizer")?e.getValue() instanceof Boolean:e.getValue() instanceof String);
        String subject=(String)v.get("subject"), people=(String)v.get("participants");
        check(!subject.isBlank() && subject.length()<=35 && !people.isBlank() && people.length()<=500
                && v.get("note").toString().length()<=500 && Set.of("","16","17","18").contains(v.get("floor")));
        var start=LocalDateTime.parse(v.get("startTime").toString().replace(' ','T'));
        var end=LocalDateTime.parse(v.get("endTime").toString().replace(' ','T'));
        int minutes=Integer.parseInt(v.get("durationMinutes").toString());
        check(start.isAfter(LocalDateTime.now(ZoneId.of("Asia/Shanghai"))) && minutes>=15 && minutes%5==0
                && Duration.between(start,end).toMinutes()>=minutes);
    }

    @Override public Answer validate(Schema schema,CardResponseRequest request) {
        var node=schema.ui().node;
        var action=node.actions.stream().filter(a->(request.source_version()+"."+a.id).equals(request.action_id()))
                .findFirst().orElseThrow(()->new IllegalArgumentException("操作不属于原卡"));
        var v=request.values();
        check(v!=null && json(v).length()<=12000);
        try {
            if (action.purchase) {
                check(v.keySet().equals(Set.of("quantity","total")) && v.get("quantity") instanceof Integer && v.get("total") instanceof Integer);
                int qty=(int)v.get("quantity");
                check(qty>=5 && qty<=1000 && (int)v.get("total")==qty*10);
            } else if ("meeting".equals(node.kind)) meeting(v);
            else {
                check(node.fields.stream().map(Field::name).toList().containsAll(v.keySet()));
                for (var field:node.fields) validateField(field,v.get(field.name));
            }
        } catch (RuntimeException invalid) { throw new IllegalArgumentException("请核对字段格式和范围"); }
        return new Answer(action.id,action.label,null,v);
    }

    // 模型定义的自由文本、备注和未授权字段只在详情回看。只转交明确允许的办理条件。
    private static final Set<String> CONDITIONS=Set.of("period","duration","quantity","day","date","startTime","endTime",
            "durationMinutes","floor","includeOrganizer","subject","participants","audience","topics","style","selection","keyword");
    // 只接受原卡中名称、标签、控件类型一致的活动字段。其他值仍只在原卡回看。
    private static String activityCondition(Field field, Object value) {
        String key=field.name.replace("_","").toLowerCase(Locale.ROOT);
        String label=field.label==null ? "" : field.label.strip();
        if (Set.of("theme","activitytheme","activitytopic","topic","activitysubject").contains(key)
                && Set.of("活动主题","主题").contains(label) && "Input".equals(field.kind)
                && value instanceof String theme && theme.matches("[\\p{L}\\p{N} ·、_-]{1,64}") && !ChoiceHandler.unsafe(theme))
            return "活动主题："+theme;
        if (Set.of("attendeecount","participantcount","peoplecount","headcount","count","people","numberofpeople").contains(key)
                && Set.of("人数","参加人数","参与人数","活动人数","参会人数").contains(label)
                && Set.of("number","Input").contains(field.kind) && value.toString().matches("[1-9][0-9]{0,4}"))
            return "人数："+value;
        return null;
    }

    @Override public String continuation(Schema schema,Answer answer) {
        var node=schema.ui().node;
        var action=node.actions.stream().filter(a->a.id.equals(answer.optionId())).findFirst().orElseThrow();
        var text=new StringBuilder("用户已提交操作：").append(action.message);
        boolean activity=false;
        for (var e:answer.values().entrySet()) {
            if (e.getValue()==null) continue;
            if (!CONDITIONS.contains(e.getKey())) {
                var condition=node.fields.stream().filter(f->f.name.equals(e.getKey())).findFirst()
                        .map(f->activityCondition(f,e.getValue()));
                if (condition.isPresent()) {
                    activity=true;
                    text.append("\n").append(condition.get());
                }
                continue;
            }
            String value=e.getValue().toString();
            check(!ChoiceHandler.unsafe(value) && value.length()<=500 && !value.contains("\n"));
            text.append("\n").append(e.getKey()).append("：").append(value);
        }
        if (activity) text.append("\n仅汇总上述可见条件。不要列出其他字段，不可推断未提供给你的字段是否填写。");
        if (action.purchase) text.append("\n预算合计：").append((int)answer.values().get("quantity")*10);
        return text.toString();
    }
}
