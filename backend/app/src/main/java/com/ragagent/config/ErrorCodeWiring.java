package com.ragagent.config;

import com.ragagent.agentmanagement.api.AgentManagementCode;
import com.ragagent.audit.api.AuditCode;
import com.ragagent.auth.api.AuthCode;
import com.ragagent.auth.api.SystemCode;
import com.ragagent.auth.api.TenantCode;
import com.ragagent.channel.api.ChannelCode;
import com.ragagent.config.api.ConfigCode;
import com.ragagent.customer.api.CustomerCode;
import com.ragagent.datasource.api.DataSourceCode;
import com.ragagent.favorite.api.FavoriteCode;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.ErrorResponseCodeMapper;
import com.ragagent.initialization.api.InitializationCode;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.wiki.api.WikiCode;
import com.ragagent.llm.api.ModelRuntimeCode;
import com.ragagent.mcp.api.McpCode;
import com.ragagent.memory.api.MemoryCode;
import com.ragagent.model.api.ModelCode;
import com.ragagent.retrieval.api.RetrievalCode;
import com.ragagent.session.api.SessionCode;
import com.ragagent.storage.api.StorageCode;
import com.ragagent.vectorstore.api.VectorStoreCode;
import com.ragagent.websearch.api.WebSearchCode;
import org.springframework.context.annotation.Configuration;

/**
 * 全部业务域业务码的集中注册点：各域 {@code <Domain>Code} 枚举在此显式登记，
 * 启动即完成重复数字码 / 非法模块段校验（fail-fast）。
 *
 * <p>注册集中在组合根而非每个域各设装配类：注册只依赖枚举常量、不装配 Bean，
 * 集中一处可让全部业务码的注册表在启动日志里一眼对账（偏离记录见
 * {@code docs/internal/plans/error-i18n-baseline/README.md} 偏离表）。
 * framework 通用码由 {@code ErrorI18nConfig} 自行注册，不在此重复。
 * 域迁移业务码时在此追加一行；删除域枚举时同步删除对应行。</p>
 */
@Configuration
public class ErrorCodeWiring {

    public ErrorCodeWiring() {
        CodeCache.register(AuthCode.class, AuthCode.values());
        CodeCache.register(TenantCode.class, TenantCode.values());
        ErrorResponseCodeMapper.registerAll(TenantCode.values(), c -> ((TenantCode) c).legacyResponseCode());
        CodeCache.register(SystemCode.class, SystemCode.values());
        ErrorResponseCodeMapper.registerAll(SystemCode.values(), c -> ((SystemCode) c).legacyResponseCode());
        ErrorResponseCodeMapper.registerAll(AuthCode.values(), c -> ((AuthCode) c).legacyResponseCode());
        CodeCache.register(AgentManagementCode.class, AgentManagementCode.values());
        ErrorResponseCodeMapper.registerAll(AgentManagementCode.values(),
                c -> ((AgentManagementCode) c).legacyResponseCode());
        CodeCache.register(InitializationCode.class, InitializationCode.values());
        ErrorResponseCodeMapper.registerAll(InitializationCode.values(),
                c -> ((InitializationCode) c).legacyResponseCode());
        CodeCache.register(ConfigCode.class, ConfigCode.values());
        ErrorResponseCodeMapper.registerAll(ConfigCode.values(),
                c -> ((ConfigCode) c).legacyResponseCode());
        CodeCache.register(AuditCode.class, AuditCode.values());
        ErrorResponseCodeMapper.registerAll(AuditCode.values(),
                c -> ((AuditCode) c).legacyResponseCode());
        CodeCache.register(MemoryCode.class, MemoryCode.values());
        ErrorResponseCodeMapper.registerAll(MemoryCode.values(),
                c -> ((MemoryCode) c).legacyResponseCode());
        CodeCache.register(FavoriteCode.class, FavoriteCode.values());
        ErrorResponseCodeMapper.registerAll(FavoriteCode.values(),
                c -> ((FavoriteCode) c).legacyResponseCode());
        CodeCache.register(ChannelCode.class, ChannelCode.values());
        ErrorResponseCodeMapper.registerAll(ChannelCode.values(),
                c -> ((ChannelCode) c).legacyResponseCode());
        CodeCache.register(DataSourceCode.class, DataSourceCode.values());
        ErrorResponseCodeMapper.registerAll(DataSourceCode.values(),
                c -> ((DataSourceCode) c).legacyResponseCode());
        CodeCache.register(CustomerCode.class, CustomerCode.values());
        ErrorResponseCodeMapper.registerAll(CustomerCode.values(),
                c -> ((CustomerCode) c).legacyResponseCode());
        CodeCache.register(KnowledgeCode.class, KnowledgeCode.values());
        ErrorResponseCodeMapper.registerAll(KnowledgeCode.values(),
                c -> ((KnowledgeCode) c).legacyResponseCode());
        CodeCache.register(WikiCode.class, WikiCode.values());
        ErrorResponseCodeMapper.registerAll(WikiCode.values(),
                c -> ((WikiCode) c).legacyResponseCode());
        CodeCache.register(SessionCode.class, SessionCode.values());
        ErrorResponseCodeMapper.registerAll(SessionCode.values(),
                c -> ((SessionCode) c).legacyResponseCode());
        CodeCache.register(ModelRuntimeCode.class, ModelRuntimeCode.values());
        ErrorResponseCodeMapper.registerAll(ModelRuntimeCode.values(),
                c -> ((ModelRuntimeCode) c).legacyResponseCode());
        CodeCache.register(ModelCode.class, ModelCode.values());
        ErrorResponseCodeMapper.registerAll(ModelCode.values(),
                c -> ((ModelCode) c).legacyResponseCode());
        CodeCache.register(VectorStoreCode.class, VectorStoreCode.values());
        ErrorResponseCodeMapper.registerAll(VectorStoreCode.values(),
                c -> ((VectorStoreCode) c).legacyResponseCode());
        CodeCache.register(RetrievalCode.class, RetrievalCode.values());
        ErrorResponseCodeMapper.registerAll(RetrievalCode.values(),
                c -> ((RetrievalCode) c).legacyResponseCode());
        CodeCache.register(WebSearchCode.class, WebSearchCode.values());
        ErrorResponseCodeMapper.registerAll(WebSearchCode.values(),
                c -> ((WebSearchCode) c).legacyResponseCode());
        CodeCache.register(StorageCode.class, StorageCode.values());
        ErrorResponseCodeMapper.registerAll(StorageCode.values(),
                c -> ((StorageCode) c).legacyResponseCode());
        CodeCache.register(McpCode.class, McpCode.values());
        ErrorResponseCodeMapper.registerAll(McpCode.values(),
                c -> ((McpCode) c).legacyResponseCode());
    }
}
