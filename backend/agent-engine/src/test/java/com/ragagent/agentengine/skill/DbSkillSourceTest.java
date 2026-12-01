package com.ragagent.agentengine.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.agentengine.api.Skill;
import com.ragagent.agentengine.api.SkillValidationException;
import com.ragagent.agentengine.spi.SkillCatalog;
import com.ragagent.agentengine.spi.SkillRecord;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 入库技能源：从 skills 表行（组装好的 SKILL.md）发现/加载技能；坏行跳过不致命。 */
class DbSkillSourceTest {

    private static SkillRecord row(String slug, String body) {
        String content = "---\nname: '" + slug + "'\nslug: '" + slug + "'\ndescription: '说明'\n---\n\n"
                + body + "\n";
        return new SkillRecord(slug, content);
    }

    @Test
    void discoversAndServesInstructionsFromRows() {
        DbSkillSource source = new DbSkillSource(List.of(row("kb-faq", "正文 A")));

        List<Skill.SkillMetadata> meta = source.discoverSkills();
        assertEquals(1, meta.size());
        assertEquals("kb-faq", meta.get(0).name());
        assertEquals("说明", meta.get(0).description());

        Skill skill = source.loadSkillInstructions("kb-faq");
        assertTrue(skill.instructions.contains("正文 A"));
        assertEquals("db:kb-faq", source.getSkillBasePath("kb-faq"));
        assertEquals(List.of(SkillCatalog.SKILL_FILE_NAME), source.listSkillFiles("kb-faq"));

        String raw = source.loadSkillFile("kb-faq", SkillCatalog.SKILL_FILE_NAME).content();
        assertTrue(raw.contains("name: 'kb-faq'"), raw);
        assertTrue(raw.contains("正文 A"), raw);
    }

    @Test
    void unknownSkillOrFileThrowsValidationError() {
        DbSkillSource source = new DbSkillSource(List.of(row("kb-faq", "正文")));
        assertThrows(SkillValidationException.class, () -> source.loadSkillInstructions("nope"));
        assertThrows(SkillValidationException.class, () -> source.loadSkillFile("kb-faq", "other.md"));
        assertThrows(SkillValidationException.class, () -> source.getSkillBasePath("nope"));
    }

    @Test
    void unparsableRowIsSkippedNotFatal() {
        SkillRecord broken = new SkillRecord("broken", "not a skill file");
        DbSkillSource source = new DbSkillSource(List.of(broken, row("ok", "正文")));
        assertEquals(1, source.discoverSkills().size());
        assertEquals("ok", source.discoverSkills().get(0).name());
    }
}
