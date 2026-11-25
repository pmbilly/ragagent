package com.ragagent.channel.support;

import java.util.List;
import java.util.Optional;

/**
 * 嵌入来源校验（L9）的 frame-ancestors 策略：把渠道的 allowedOrigins
 * 翻译成 {@code Content-Security-Policy: frame-ancestors …} 的指令值。
 *
 * <h2>为什么需要它</h2>
 * <p>L0 实测证实：嵌入页内部 API 请求携带的来源是<b>嵌入域名</b>（挂件页的部署域），
 * 而渠道白名单按原语义要同时容纳宿主域名与嵌入域名——嵌入域名一旦进清单，
 * 任何能把 iframe 指向嵌入部署的站点都能通过 API 层校验（未授权嵌入）。
 * {@code frame-ancestors} 由浏览器在<b>框架层</b>拦截：清单只保留宿主域名，
 * 未授权站点根本加载不出挂件页。</p>
 *
 * <h2>下发方式</h2>
 * <p>本类只产出指令值；由 {@code /api/v1/embed-frame-policy/{channelId}} 端点
 * 以 {@code Content-Security-Policy} 响应头返回，部署侧（nginx {@code auth_request}
 * 子请求 + {@code add_header}）把它附加到 {@code /embed/} 静态响应上。</p>
 *
 * <h2>规则</h2>
 * <ul>
 *   <li>渠道不存在 / 清单为空集合 → 无策略（不下发头；挂件页自身会显示渠道无效）；</li>
 *   <li>清单含 {@code *} → 无策略（允许所有嵌入者，无需拦截）；</li>
 *   <li>清单项全部为空白 → {@code frame-ancestors 'none'}（与过滤器"空清单全拒"一致）；</li>
 *   <li>普通清单 → {@code frame-ancestors 'self' <origin…>}（{@code 'self'} 保住
 *       控制台的同源预览 iframe）；{@code *.domain} 通配原样保留（CSP 支持该形态）。</li>
 * </ul>
 */
public final class EmbedFramePolicy {

    /** CSP 指令名（nginx auth_request_set 取的就是这个头的值）。 */
    public static final String CSP_HEADER = "Content-Security-Policy";

    private EmbedFramePolicy() {
    }

    /**
     * 由允许清单产出 frame-ancestors 指令值；空 Optional 表示不下发 CSP 头。
     *
     * @param allowedOrigins 渠道的 allowedOrigins 清单（原始 JSON 数组元素）
     */
    public static Optional<String> forAllowlist(List<String> allowedOrigins) {
        if (allowedOrigins == null || allowedOrigins.isEmpty()) {
            return Optional.empty();
        }
        List<String> cleaned = allowedOrigins.stream()
                .map(o -> o == null ? "" : o.trim())
                .filter(o -> !o.isEmpty())
                .toList();
        if (cleaned.isEmpty()) {
            return Optional.of("frame-ancestors 'none'");
        }
        if (cleaned.contains("*")) {
            return Optional.empty();
        }
        return Optional.of("frame-ancestors 'self' " + String.join(" ", cleaned));
    }
}
