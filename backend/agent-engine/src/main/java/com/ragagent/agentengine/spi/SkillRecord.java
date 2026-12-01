package com.ragagent.agentengine.spi;

/** 运行期技能行：slug 作为身份，content 为 SKILL.md 原文（名称/描述由解析器得出）。 */
public record SkillRecord(String slug, String content) {
}
