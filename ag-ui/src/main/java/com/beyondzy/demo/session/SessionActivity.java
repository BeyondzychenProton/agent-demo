package com.beyondzy.demo.session;

import com.beyondzy.demo.readmodel.UserMessageOrigin;
import io.agentscope.core.message.Msg;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionInbox;
import io.agentscope.core.session.SessionLog;

/** 在线提交与离线回填共用用户消息判定。审批、恢复、模型输出不改变排序。 */
final class SessionActivity {
    long first;
    long last;
    String preview;

    void observe(SessionEvent event) {
        if ("inbox/accepted".equals(event.type()))
            observe(event.payload(SessionInbox.Command.class), event.occurredAt());
    }

    void observe(SessionInbox.Command command, long time) {
        if ("submit".equals(command.kind()) || "steer".equals(command.kind())) {
            for (var message : command.messages()) record(message, time);
        }
    }

    private void record(Msg message, long time) {
        if (message == null || !UserMessageOrigin.chatInput(message)) return;
        String text = message.getTextContent();
        if (time <= 0 || text == null || text.isBlank()) return;
        Object accepted = message.getMetadata() == null ? null : message.getMetadata().get("chat_input_accepted_at");
        if (accepted instanceof Number n) time = n.longValue();
        if (preview == null) {
            first = time;
            var receipt = com.beyondzy.demo.contract.UiSubmissionReceipt.read(message.getMetadata());
            preview = ThreadCatalog.title(receipt == null ? text : receipt.action());
        }
        last = Math.max(last, time);
    }

    static SessionActivity history(SessionLog log) {
        var activity = new SessionActivity();
        var inbox = log.inbox();
        for (var event : inbox.scan(0, inbox.head().seq())) activity.observe(event);
        if (activity.preview == null) {
            var origin = new UserMessageOrigin();
            for (var event : log.scan(0, log.head().seq())) activity.record(origin.observe(event), event.occurredAt());
        }
        return activity;
    }
}
