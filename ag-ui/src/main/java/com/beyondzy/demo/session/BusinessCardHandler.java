package com.beyondzy.demo.session;

import java.util.*;
import com.beyondzy.demo.web.chat.req.CardResponseRequest;

interface BusinessCardHandler {
    record Schema(String question,List<HitlService.ChoiceOption> options,OpenUiCardHandler.Ui ui) {
        Schema(String question,List<HitlService.ChoiceOption> options) { this(question,options,null); }
    }
    record Answer(String optionId,String label,String otherText,Map<String,Object> values) {
        Answer(String optionId,String label,String otherText) { this(optionId,label,otherText,null); }
    }
    Answer validate(Schema schema,CardResponseRequest request);
    String continuation(Schema schema,Answer answer);
}

final class ChoiceHandler implements BusinessCardHandler {
    @Override public Answer validate(Schema schema,CardResponseRequest request) {
        var values=request.values();
        if (!"choose".equals(request.action_id()) || values==null || !(values.get("option_id") instanceof String id))
            throw new IllegalArgumentException("请选择原卡选项");
        if (id.equals("__decline") && values.size()==1) return new Answer(id,"不采用这些方案",null);
        var option=schema.options().stream().filter(o->o.id().equals(id)).findFirst()
                .orElseThrow(()->new IllegalArgumentException("选项不在原始方案中"));
        String text=null;
        if (option.requiresInput()) {
            if (values.size()!=2 || !(values.get("other_text") instanceof String raw)
                    || raw.isBlank() || raw.strip().length()>1000 || unsafe(raw))
                throw new IllegalArgumentException("请填写普通业务信息，最多1000字符，勿输入凭据或敏感信息");
            text=raw.strip();
        } else if (values.size()!=1) throw new IllegalArgumentException("该选项不支持自填内容");
        return new Answer(id,option.label(),text);
    }

    private static final java.util.regex.Pattern SENSITIVE=java.util.regex.Pattern.compile("(?i)密码|验证码|口令|身份证|银行卡|密钥|bearer\\s|password|api[_ -]?key|access[_ -]?token|sk-[a-z0-9_-]{12,}|[0-9]{11,}");
    static boolean unsafe(String value) {
        return SENSITIVE.matcher(value).find();
    }

    @Override public String continuation(Schema schema,Answer a) {
        return "原业务问题："+schema.question()+"\n用户答复："+a.label()+"（选项 "+a.optionId()+"）"
                +(a.otherText()==null?"":"\n补充："+a.otherText());
    }
}
