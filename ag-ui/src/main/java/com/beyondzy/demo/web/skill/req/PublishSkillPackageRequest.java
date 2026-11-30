package com.beyondzy.demo.web.skill.req;

import io.swagger.v3.oas.annotations.media.Schema;

/** 技能包发布时使用客户端读取的草稿版本。 */
@Schema(description = "发布技能包")
public record PublishSkillPackageRequest(@Schema(description = "草稿并发版本") String revision) {}
