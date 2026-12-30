package com.beyondzy.demo.service.agent;

import com.beyondzy.demo.mcp.mantianxing.MeetingReceipt;
import com.beyondzy.demo.mcp.mantianxing.MeetingVerification;
import com.beyondzy.demo.contract.ApprovalPresentation;
import com.beyondzy.demo.session.HitlService.Interaction;
import com.beyondzy.demo.support.Payloads;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.session.SessionEvent;
import java.util.*;

/** 纯日志核对，不发送业务请求。会议标识只在服务端做关联。 */
final class WorkReceipts {
    static final String START = "specialist/meeting-check-started";
    static final String END = "specialist/meeting-check-finished";
    record Creation(String call, String meeting, Map<String,Object> approved) {}
    private WorkReceipts() {}

    static boolean reservation(Map<String,String> identity) {
        return identity != null && "mantianxing".equals(identity.get("serviceKey"))
                && "room.reserve".equals(identity.get("sourceToolKey"));
    }

    /** 只收紧原审批，历史请求也按相同规则展示和接收。绝不覆盖原调用、原缺口或执行参数。 */
    static ApprovalPresentation approval(Interaction request) {
        var saved = request.hitl().presentation();
        if (saved == null || !"mantianxing".equals(saved.toolIdentity().get("serviceKey"))) return saved;
        var args = request.call() == null ? null : request.call().getInput();
        var issues = new ArrayList<>(saved.missingDetails());
        var fields = saved.fields();
        if (reservation(saved.toolIdentity())) {
            var invalid = MeetingVerification.bookingIssues(args);
            if (invalid.isEmpty()) return saved;
            issues.addAll(invalid);
            // 错误类型的入参可能落入通用 JSON 展示，不能把原始名单交给前端。
            fields = fields.stream().filter(f -> !f.coveredArgumentPaths().contains("/attendeePhones")).toList();
        } else if ("calendar.verify".equals(saved.toolIdentity().get("sourceToolKey"))) {
            var safe = new ArrayList<ApprovalPresentation.Field>();
            for (var field : fields) {
                if (field.coveredArgumentPaths().contains("/meetingId")) continue;
                if (field.coveredArgumentPaths().contains("/phones")) {
                    int count = args != null && args.get("phones") instanceof List<?> phones ? phones.size() : 0;
                    safe.add(new ApprovalPresentation.Field(field.key(),"参会范围",count+" 人，仅允许核验原预约名单",
                            field.coveredArgumentPaths(),field.sourceRefs()));
                } else safe.add(field);
            }
            fields = List.copyOf(safe);
        } else return saved;
        return new ApprovalPresentation(saved.schemaVersion(),saved.origin(),saved.generatedAt(),saved.toolCallId(),
                saved.turnId(),saved.toolIdentity(),saved.configVersion(),saved.operationName(),saved.impactText(),
                fields,saved.approvalBlocked() || !issues.isEmpty(),List.copyOf(issues),saved.actions());
    }

    /** 预约结果可能因断连而缺少业务元数据。只要原审批已通过，就不能据此再发起预约。 */
    static boolean approvedReservation(List<SessionEvent> facts, String exceptCall) {
        return com.beyondzy.demo.session.HitlService.project(facts,List.of()).values().stream()
                .filter(i -> "approved".equals(i.hitl().interactionStatus()))
                .map(i -> i.hitl().presentation()).filter(Objects::nonNull)
                .anyMatch(p -> reservation(p.toolIdentity())
                        && (exceptCall == null || !exceptCall.equals(p.toolCallId())));
    }

    static boolean hasCreation(List<SessionEvent> facts) {
        return facts.stream().filter(e -> "tool/result".equals(e.type()) && e.data().get("message") != null)
                .flatMap(e -> Payloads.message(e.data().get("message")).getContentBlocks(ToolResultBlock.class).stream())
                .anyMatch(r -> r.getMetadata().get(MeetingReceipt.KEY) instanceof Map<?,?> data
                        && "CREATED".equals(data.get("status")));
    }

    /** 先验证原审批和唯一写入结果，再从可信元数据中取回核验目标。 */
    static Creation pending(String turn, List<SessionEvent> facts) {
        return pending(turn,facts,null);
    }

    static Creation pending(String turn, List<SessionEvent> facts, String checking) {
        if (facts.stream().anyMatch(e -> START.equals(e.type()) || END.equals(e.type()))) return null;
        var requests = new HashMap<>(com.beyondzy.demo.session.HitlService.project(facts,List.of()));
        // 人工核验刚获批准，尚未产生结果。只排除这条核验自身，保留原预约审批。
        if (checking != null) requests.remove(checking);
        if (!"CREATED".equals(reconcile(turn,List.copyOf(requests.values()),facts))) return null;
        for (var event : facts) {
            if (!turn.equals(event.turnId()) || !"tool/result".equals(event.type())) continue;
            var msg = Payloads.message(event.data().get("message"));
            for (var result : msg.getContentBlocks(ToolResultBlock.class))
                if (result.getMetadata().get(MeetingReceipt.KEY) instanceof Map<?,?> receipt
                        && "CREATED".equals(receipt.get("status"))) {
                    var request = requests.get(result.getId());
                    if (request == null || request.call() == null || request.call().getInput() == null) return null;
                    return new Creation(result.getId(), (String)receipt.get("meeting"),request.call().getInput());
                }
        }
        return null;
    }

    static String reconcile(String turn, List<Interaction> requests, List<SessionEvent> facts) {
        var approved = requests.stream().filter(i -> turn.equals(i.turnId())
                && "approved".equals(i.hitl().interactionStatus())).toList();
        var writes = new ArrayList<com.beyondzy.demo.contract.ApprovalPresentation>();
        for (var request : approved) {
            var p = request.hitl().presentation();
            if (p == null || p.approvalBlocked() || !"snapshot".equals(p.origin()) || !turn.equals(p.turnId())
                    || !"mantianxing".equals(p.toolIdentity().get("serviceKey"))) return "";
            String tool = p.toolIdentity().get("sourceToolKey");
            if ("room.reserve".equals(tool) || "meeting.cancel".equals(tool)) writes.add(p);
            else if (!"calendar.verify".equals(tool)) return "";
        }
        // 一个委派有多笔写入时，不用其中一笔回执代表整个委派。
        if (writes.size()!=1) return "";
        var write = writes.getFirst();
        var ids = new HashSet<String>();
        String meeting = null;
        String state = "";
        Map<?,?> check = null;
        boolean finished = false;
        for (var event : facts) {
            if (!turn.equals(event.turnId())) continue;
            if (START.equals(event.type()) || END.equals(event.type())) {
                var data = event.data();
                if (!"CREATED".equals(state) || !write.toolCallId().equals(data.get("call"))
                        || !meeting.equals(data.get("meeting")) || !(data.get("identity") instanceof Map<?,?> identity)
                        || !"mantianxing".equals(identity.get("serviceKey"))
                        || !"calendar.verify".equals(identity.get("sourceToolKey"))) return "";
                if (START.equals(event.type())) {
                    if (check != null) return "";
                    check = identity;
                } else {
                    if (finished || !identity.equals(check)) return "";
                    finished = true;
                    if (Boolean.TRUE.equals(data.get("verified"))) state = "VERIFIED";
                }
                continue;
            }
            if (!"tool/result".equals(event.type()) || event.data().get("message") == null) continue;
            var msg = Payloads.message(event.data().get("message"));
            for (var result : msg.getContentBlocks(ToolResultBlock.class)) {
                if (result.getId() == null || !ids.add(result.getId())) return "";
                // 旧轮次中模型可能先尝试加载不存在的技能。只忽略预约前独立的本地加载错误，
                // 不跳过同号结果、业务回执、核验失败或其他不明调用。
                if (meeting == null && result.getState() == ToolResultState.ERROR
                        && "load_skill_through_path".equals(result.getName())
                        && result.getMetadata().isEmpty()
                        && approved.stream().noneMatch(r -> result.getId().equals(r.hitl().presentation().toolCallId())))
                    continue;
                if (result.getState() != ToolResultState.SUCCESS) return "";
                if (!(result.getMetadata().get(MeetingReceipt.KEY) instanceof Map<?,?> receipt)) continue;
                if (!(receipt.get("identity") instanceof Map<?,?> identity)
                        || !"mantianxing".equals(identity.get("serviceKey"))
                        || !Objects.equals(result.getName(), identity.get("registeredName"))
                        || !(receipt.get("meeting") instanceof String target)) return "";
                if ("calendar.verify".equals(identity.get("sourceToolKey"))) {
                    if (check != null || !"CREATED".equals(state) || !target.equals(meeting)
                            || !"VERIFIED".equals(receipt.get("status"))) return "";
                    state = "VERIFIED";
                    continue;
                }
                if (meeting != null || !result.getId().equals(write.toolCallId())
                        || !identity.equals(write.toolIdentity())) return "";
                meeting = target;
                if ("room.reserve".equals(identity.get("sourceToolKey")) && "CREATED".equals(receipt.get("status")))
                    state = "CREATED";
                else if ("meeting.cancel".equals(identity.get("sourceToolKey")) && "CANCELLED".equals(receipt.get("status")))
                    state = "CANCELLED";
                else return "";
            }
        }
        if (approved.stream().anyMatch(i -> !ids.contains(i.hitl().presentation().toolCallId()))) return "";
        return state;
    }
}
