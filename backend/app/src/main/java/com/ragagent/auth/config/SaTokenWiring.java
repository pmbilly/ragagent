package com.ragagent.auth.config;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.dao.SaTokenDao;
import cn.dev33.satoken.json.SaJsonTemplateForJackson;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;

/**
 * Sa-Token 运行时基座：JSON 序列化模板 + DAO 注入。
 *
 * <p>不引入 starter：其自动配置会额外注册请求上下文/CORS/firewall 三个 Servlet
 * filter，而本仓的鉴权链（AuthFilter + RoutePolicy）已经自持，额外 filter 只会
 * 扩大行为面。此处只装 Sa-Token 需要的两件基础设施：</p>
 * <ul>
 *   <li>Jackson 模板——Redis 会话/临时令牌的对象序列化；</li>
 *   <li>DAO——生产为 {@code SaTokenDaoForRedisTemplate} 自动配置 bean；
 *       未启用 Redis 的测试档没有该 bean，SaManager 回落进程内默认 DAO。</li>
 * </ul>
 */
@Configuration
public class SaTokenWiring {

    public SaTokenWiring(ObjectProvider<SaTokenDao> daoProvider) {
        // 先定 JSON 模板，再取 DAO：DAO 首次序列化时模板必须已就位
        SaManager.setSaJsonTemplate(new SaJsonTemplateForJackson());
        SaTokenDao dao = daoProvider.getIfAvailable();
        if (dao != null) {
            SaManager.setSaTokenDao(dao);
        }
    }
}
