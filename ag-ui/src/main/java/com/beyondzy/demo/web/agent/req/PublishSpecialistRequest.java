package com.beyondzy.demo.web.agent.req;

import com.beyondzy.demo.domain.agent.Specialist;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "专业岗位发布请求")
public record PublishSpecialistRequest(
        @Schema(description = "预期前置版本，首次发布为 0") Long expectedRevision,
        @Schema(description = "本次发布的完整岗位定义") Specialist definition) {}
