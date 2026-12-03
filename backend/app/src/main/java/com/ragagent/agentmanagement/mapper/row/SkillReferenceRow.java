package com.ragagent.agentmanagement.mapper.row;

/** 技能引用检查投影：agent 行 + 是否全选模式。 */
public class SkillReferenceRow {

    private Long id;
    private String name;
    private boolean isBuiltin;
    private boolean allMode;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public boolean isBuiltin() {
        return isBuiltin;
    }

    public void setBuiltin(boolean builtin) {
        isBuiltin = builtin;
    }

    public boolean isAllMode() {
        return allMode;
    }

    public void setAllMode(boolean allMode) {
        this.allMode = allMode;
    }
}
