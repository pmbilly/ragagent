package com.ragagent.agentengine;

import com.ragagent.agentengine.prompt.PinnedSkillInfo;
import com.ragagent.agentengine.prompt.PinnedSkillInstructions;
import com.ragagent.agentengine.skills.Skill;
import com.ragagent.agentengine.skills.SkillDisclosureLevels;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 技能披露：pinned 正文解析与运行期元数据转换。
 */
final class SkillDisclosure {

    private static final Logger log = LoggerFactory.getLogger(SkillDisclosure.class);

    private SkillDisclosure() {
    }

    static List<PinnedSkillInstructions> resolvePinnedSkillInstructions(
            SkillDisclosureLevels manager, List<PinnedSkillInfo> pinned) {
        List<PinnedSkillInstructions> out = new ArrayList<>();
        if (manager == null || !manager.isEnabled() || pinned == null) {
            return out;
        }
        for (PinnedSkillInfo item : pinned) {
            if (item == null || item.name() == null || item.name().isEmpty()) {
                continue;
            }
            try {
                Skill skill = manager.loadSkill(item.name());
                out.add(new PinnedSkillInstructions(item.name(), skill.instructions));
            } catch (Exception e) {
                log.warn("[Agent][Prompt] pinned skill \"{}\" not injected", item.name(), e);
            }
        }
        return out;
    }

    static List<SkillMetadata> toAgentSkillMetadata(List<Skill.SkillMetadata> in) {
        if (in == null) {
            return null;
        }
        List<SkillMetadata> out = new ArrayList<>(in.size());
        for (Skill.SkillMetadata m : in) {
            out.add(new SkillMetadata(m.name(), m.description(), m.basePath()));
        }
        return out;
    }

}
