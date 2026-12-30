package com.beyondzy.demo.web.chat.req;

import com.beyondzy.demo.contract.SelectedChatSkill;
import io.swagger.v3.oas.annotations.media.Schema;

/** 一次幂等用户提交。 */
@Schema(description = "提交聊天消息")
public record SubmitTurnRequest(
        @Schema(description = "重试保持不变的请求编号") String request_id,
        @Schema(description = "用户消息正文") String message,
        @Schema(description = "本次指定技能，可空") SelectedChatSkill selected_skill,
        @Schema(description = "本次页面支持的 UI 协议版本，可空") String ui_version,
        @Schema(description = "本次Web展示渠道，可空") String ui_channel,
        @Schema(description = "表单提交展示说明，可空") com.beyondzy.demo.contract.UiSubmissionReceipt.Spec ui_submission,
        @Schema(description = "本次HTML协议版本，可空") String html_ui_version,
        @Schema(description = "按选择顺序提交的暂存文件 ID，可空") java.util.List<String> attachment_ids,
        @Schema(description = "员工主动引用的固定岗位成果版本，可空") String work_reference) {
    public SubmitTurnRequest(String request_id, String message, SelectedChatSkill selected_skill, String ui_version,
            String ui_channel, com.beyondzy.demo.contract.UiSubmissionReceipt.Spec ui_submission, String html_ui_version,
            java.util.List<String> attachment_ids) {
        this(request_id, message, selected_skill, ui_version, ui_channel, ui_submission, html_ui_version, attachment_ids, null);
    }
    public SubmitTurnRequest(String request_id, String message, SelectedChatSkill selected_skill, String ui_version,
            String ui_channel, com.beyondzy.demo.contract.UiSubmissionReceipt.Spec ui_submission, String html_ui_version) {
        this(request_id, message, selected_skill, ui_version, ui_channel, ui_submission, html_ui_version, null);
    }
    public SubmitTurnRequest(String request_id, String message, SelectedChatSkill selected_skill, String ui_version, String ui_channel, com.beyondzy.demo.contract.UiSubmissionReceipt.Spec ui_submission) {
        this(request_id, message, selected_skill, ui_version, ui_channel, ui_submission, null);
    }
    public SubmitTurnRequest(String request_id, String message, SelectedChatSkill selected_skill, String ui_version, String ui_channel) {
        this(request_id, message, selected_skill, ui_version, ui_channel, null);
    }
    public SubmitTurnRequest(String request_id, String message, SelectedChatSkill selected_skill, String ui_version) {
        this(request_id, message, selected_skill, ui_version, null);
    }
    public SubmitTurnRequest(String request_id, String message, SelectedChatSkill selected_skill) {
        this(request_id, message, selected_skill, null);
    }
}
