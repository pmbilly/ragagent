package com.ragagent.channel.service.im;

import com.ragagent.customer.api.ImBindingPort;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * IM 内的账号绑定入口：识别 {@code 绑定 <6位码>} / {@code bind <code>} 并消费绑定码，
 * 以及问答前解析当前 IM 账号绑定的 customerId。
 *
 * <p>绑定表与码都在客户域，本类只经 {@link ImBindingPort}；端口缺席（裁剪部署）时
 * 识别为"未启用"，不影响普通问答。</p>
 */
@Component
public class ImCustomerBindings {

    private static final Pattern BIND_COMMAND =
            Pattern.compile("^(?:绑定|bind)\\s+(\\d{6})$", Pattern.CASE_INSENSITIVE);

    private final ObjectProvider<ImBindingPort> ports;

    public ImCustomerBindings(ObjectProvider<ImBindingPort> ports) {
        this.ports = ports;
    }

    /** 是否是绑定指令（不区分大小写；前后空白忽略）。 */
    public boolean looksLike(String content) {
        return content != null && BIND_COMMAND.matcher(content.trim()).matches();
    }

    /** 执行绑定；端口缺席返回 {@code unavailable}。 */
    public String bind(long tenantId, String platform, String openId, String content) {
        ImBindingPort port = ports.getIfAvailable();
        if (port == null) {
            return "unavailable";
        }
        Matcher matcher = BIND_COMMAND.matcher(content == null ? "" : content.trim());
        if (!matcher.matches()) {
            return ImBindingPort.BindResult.NOT_FOUND;
        }
        return port.bind(tenantId, platform, openId, matcher.group(1)).status();
    }

    /** 当前 IM 账号绑定的 customerId；未绑定/端口缺席返回空串。 */
    public String customerId(long tenantId, String platform, String openId) {
        ImBindingPort port = ports.getIfAvailable();
        return port == null ? "" : port.resolveCustomerId(tenantId, platform, openId);
    }
}
