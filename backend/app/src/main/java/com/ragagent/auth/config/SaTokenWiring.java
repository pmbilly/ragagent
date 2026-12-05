package com.ragagent.auth.config;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.dao.SaTokenDao;
import cn.dev33.satoken.json.SaJsonTemplateForJackson;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

/**
 * Sa-Token 运行时基座：JSON 序列化模板 + DAO 注入。
 *
 * <p>不引入 starter：其自动配置会额外注册请求上下文/CORS/firewall 三个 Servlet
 * filter，而本仓的鉴权链（AuthFilter + RoutePolicy）已经自持，额外 filter 只会
 * 扩大行为面。此处只装 Sa-Token 需要的两件基础设施：</p>
 * <ul>
 *   <li>Jackson 模板——Redis 会话/临时令牌的对象序列化；</li>
 *   <li>DAO——生产为 {@code sa-token-redis-template} 的自动配置 bean；
 *       未启用 Redis 的测试档没有该 bean，SaManager 回落进程内默认 DAO。</li>
 * </ul>
 *
 * <p><b>fail-fast 护栏</b>：{@code ragagent.auth.sa-token-redis-required=true}（生产默认）
 * 时 DAO bean 缺失直接启动失败。防护对象是升级回归——若未来 sa-token 的自动装配
 * 工件结构变化（聚合件/自动配置注册表移动）导致 DAO 静默消失，回落内存 DAO 会造成
 * 多副本会话不共享（用户随机掉线）且零报错；显性失败把这类静默退化变可见。</p>
 */
@Configuration
public class SaTokenWiring {

    public SaTokenWiring(ObjectProvider<SaTokenDao> daoProvider,
            @Value("${ragagent.auth.sa-token-redis-required:false}") boolean redisRequired) {
        // 先定 JSON 模板，再取 DAO：DAO 首次序列化时模板必须已就位
        SaManager.setSaJsonTemplate(new SaJsonTemplateForJackson());
        SaTokenDao dao = daoProvider.getIfAvailable();
        if (dao != null) {
            SaManager.setSaTokenDao(dao);
        } else if (redisRequired) {
            throw new IllegalStateException("Sa-Token Redis DAO bean 缺失而 ragagent.auth."
                    + "sa-token-redis-required=true——拒绝静默回落进程内会话（多副本会话不共享），"
                    + "请核对 sa-token-redis-template 自动装配是否被排除或升级后结构变化");
        }
    }
}
