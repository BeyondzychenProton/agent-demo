package com.beyondzy.demo.service.chat.impl;

import com.beyondzy.demo.config.chat.OfficeSandboxFactory;
import com.beyondzy.demo.service.chat.ChatFileService;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.session.SessionRecorder;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.harness.agent.artifact.*;

/** 唯一交付入口。原生工具在 target 前已下载，故在这里先校验参数，再经本次绑定限流。 */
public final class LocalArtifactDeliveryTarget implements ArtifactDeliveryTarget {
    private final OfficeSandboxFactory office;
    private final ChatFileService files;

    public LocalArtifactDeliveryTarget(OfficeSandboxFactory office, ChatFileService files) {
        this.office = office;
        this.files = files;
    }

    @Tool(name = "deliver_artifact", description = "交付已重开核验的 outputs/ 下单个允许格式的成品。先核验再交付，不得覆盖。")
    public ToolResultBlock deliverArtifact(RuntimeContext context,
            @ToolParam(name = "filePath", description = "例如 outputs/result.xlsx") String path,
            @ToolParam(name = "fileName", description = "下载展示名，保留原扩展名", required = false) String name,
            @ToolParam(name = "description", description = "简短用途", required = false) String description,
            @ToolParam(name = "force", description = "只能为 false", required = false) Boolean force) {
        try {
            if (Boolean.TRUE.equals(force) || path == null || !path.startsWith("outputs/"))
                return ToolResultBlock.error("仅允许另存 outputs/ 下的成品");
            String source = path.substring(8);
            WorkbookValidation.name(source);
            String safe = WorkbookValidation.name(name == null || name.isBlank() ? source : name);
            if (!files.formats().require(source, true).equals(files.formats().require(safe, true)))
                return ToolResultBlock.error("文件格式与展示名不符");
            byte[] bytes = office.download(context, path);
            var result = deliver(context, new ArtifactDeliveryRequest(path, bytes, safe, description, false));
            return result.successful() ? ToolResultBlock.text(result.message()) : ToolResultBlock.error(result.error());
        } catch (RuntimeException error) {
            return ToolResultBlock.error("文件未交付，请核对来源、大小、格式和当前权限");
        }
    }

    @Override public ArtifactDeliveryResult deliver(RuntimeContext context, ArtifactDeliveryRequest request) {
        try {
            var run = office.currentRun(context);
            String turn = (String) context.get(SessionRecorder.TURN_ID_KEY);
            var saved = files.deliver(run, turn, request.fileName(), request.content(), request.force());
            String purpose = request.description() == null ? "" : request.description().strip();
            return ArtifactDeliveryResult.success(saved.file_id() + " · files/" + saved.file_id() + "." + files.formats().require(saved.name(), true) + " · "
                    + saved.name() + " · " + purpose.substring(0, Math.min(120, purpose.length())));
        } catch (RuntimeException error) {
            return ArtifactDeliveryResult.fail("本轮已使用该名称，请换名另存".equals(error.getMessage())
                    ? error.getMessage() : "交付未确认，请核对原版本");
        }
    }
}
