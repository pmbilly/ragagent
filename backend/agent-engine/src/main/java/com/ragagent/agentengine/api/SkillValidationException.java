package com.ragagent.agentengine.api;

/** 技能文件 frontmatter/正文校验失败（API 层映射 400）。 */
public final class SkillValidationException extends RuntimeException {
    public SkillValidationException(String message) {
        super(message);
    }

    public SkillValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
