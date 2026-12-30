package com.beyondzy.demo.service.agent;

import com.beyondzy.demo.service.skill.support.SkillJson;
import io.agentscope.core.message.Msg;
import java.util.Map;

/** 与提交命令一次落入 Inbox。主会话原文、员工身份和其他岗位的历史不进入委派正文。 */
record Assignment(String taskId, String title, String rootTurn, String goal, String constraints,
                  String materials, String delivery, boolean operation, String follows) {
    static final String TAG = "specialist_assignment_v1";

    static Assignment read(Msg msg) { return read(msg.getMetadata()); }
    static Assignment read(Map<String, Object> metadata) {
        if (!metadata.containsKey(TAG)) return null;
        return SkillJson.read((String)metadata.get(TAG), Assignment.class);
    }

    String json() { return SkillJson.write(this); }

    String brief() {
        return "受托目标：" + goal + "\n用户限制与口径：" + constraints + "\n获准材料与版本：" + materials
                + "\n期望交付：" + delivery + "\n"
                + (operation ? "可按目标申请具体操作，不得自行扩大授权。" : "仅查询或分析，禁止写操作。");
    }
}
