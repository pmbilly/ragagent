package com.ragagent.framework.jsonbind;

import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.SerializationConfig;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.BeanPropertyWriter;
import com.fasterxml.jackson.databind.ser.BeanSerializerModifier;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import java.util.List;

/**
 * 契约 JSON 的对象 ID 序列化规则：Long/long 且属性名为 id / *Id / *_id 时输出十进制字符串。
 *
 * <p>为什么用全局属性规则而不是逐字段注解：V1 的代理键全部是 bigint，外部协议面要求
 * 字符串（JS 的 number 只有 53 位精度）；逐字段漏标一次就会产生难查的精度 bug。
 * {@code seqId} 是显示序号，不是对象主键，保持 number。</p>
 *
 * <p>挂在 JsonMappers 的读写 mapper（MVC/SSE/事件/jsonb）：JSON 中的对象 ID 一律十进制字符串；
 * 领域内部与 DB bigint 仍保留 Long。</p>
 */
public final class LongIdJsonModule extends SimpleModule {

    private static final long serialVersionUID = 1L;

    public LongIdJsonModule() {
        super("ragagent-long-id-json");
        setSerializerModifier(new IdPropertySerializerModifier());
    }

    /** 对象 ID 属性名判定：id / *Id / *_id；显示序号 seqId 例外。 */
    public static boolean isObjectIdPropertyName(String name) {
        if (name == null || name.equals("seqId") || name.equals("tagId")) {
            return false;
        }
        return name.equals("id") || name.equals("nextCursor") || name.endsWith("Id") || name.endsWith("_id");
    }

    /** 对象 ID 属性判定：Long/long 且名称符合 {@link #isObjectIdPropertyName}. */
    public static boolean isObjectIdProperty(String name, Class<?> type) {
        return (type == Long.class || type == Long.TYPE) && isObjectIdPropertyName(name);
    }

    private static final class IdPropertySerializerModifier extends BeanSerializerModifier {

        @Override
        public List<BeanPropertyWriter> changeProperties(SerializationConfig config,
                BeanDescription beanDesc, List<BeanPropertyWriter> beanProperties) {
            for (BeanPropertyWriter property : beanProperties) {
                if (property.getSerializer() == null
                        && isObjectIdProperty(property.getName(), property.getType().getRawClass())) {
                    property.assignSerializer(ToStringSerializer.instance);
                }
            }
            return beanProperties;
        }
    }
}
