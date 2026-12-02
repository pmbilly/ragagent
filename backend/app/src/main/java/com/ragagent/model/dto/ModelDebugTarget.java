package com.ragagent.model.dto;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.model.domain.Model;
import com.ragagent.modelruntime.api.ModelParameters;

/** 调试面需要的模型字段投影：控制器不再直接持有 {@link Model}。 */
public record ModelDebugTarget(
        String id,
        String name,
        String type,
        String source,
        String status,
        boolean isDefault,
        ModelParameters parameters) {

    public static ModelDebugTarget from(Model model) {
        return new ModelDebugTarget(
                IdCodec.format(model.getId()),
                model.getName(),
                model.getType(),
                model.getSource(),
                model.getStatus(),
                model.isIsDefault(),
                model.getParameters());
    }
}
