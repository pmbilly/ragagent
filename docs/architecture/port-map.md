# Port 对照表

> 由 `scripts/generators/gen-port-map.py` 从代码生成，**不要手改**；`--check` 守卫防漂移。
> 读代码时先查这张表：接口 → 实现在哪个类 → 谁在调用。

## 统计

- 域内（可评估内联）：**13**
- 域间（解耦）：**48**
- 装配点实现（不参与内联判定）：**6**
- 跨模块（必要）：**7**

## 明细

| Port | 实现类 | 实现模块 | 调用方域 | 类型 |
|---|---|---|---|---|
| `AdminUserCommandPort` | `AdminUserAdapter` | backend/app | auth | 域内（可评估内联） |
| `AdminUserPort` | `AdminUserAdapter` | backend/app | auth | 域内（可评估内联） |
| `AgentSuggestionPort` | `CustomAgentService` | backend/app | session | 域间（解耦） |
| `AuditActorLookupPort` | `AuditActorLookupAdapter` | backend/app | audit | 域间（解耦） |
| `AuditWritePort` | `AuditWriteAdapter` | backend/app | agentmanagement、auth、channel、customer、datasource、knowledge、session | 域间（解耦） |
| `AvatarAssetPort` | `LocalAvatarAssetStore` | backend/app | auth、storage | 域间（解耦） |
| `ChunkFaqReadPort` | `ChunkFaqReadAdapter` | backend/app | channel、knowledge、session | 域间（解耦） |
| `ChunkPort` | `ChunkPortAdapter` | backend/app | knowledge | 域内（可评估内联） |
| `ChunkQueryPort` | `KnowledgeChunkPipelineAdapter` | backend/app | session | 域间（解耦） |
| `ChunkQuestionPort` | `ChunkQuestionService` | backend/app | knowledge | 域内（可评估内联） |
| `CustomerAccountPort` | `CustomerAccountAdapter` | backend/app | channel、customer | 域间（解耦） |
| `CustomerActivityPort` | `CustomerActivityAdapter` | backend/app | customer | 域间（解耦） |
| `CustomerMemoryErasurePort` | `CustomerMemoryErasureAdapter` | backend/app | customer | 域间（解耦） |
| `CustomerMemoryStatsPort` | `CustomerMemoryStatsAdapter` | backend/app | customer | 域间（解耦） |
| `CustomerSessionErasurePort` | `CustomerSessionErasureAdapter` | backend/app | customer | 域间（解耦） |
| `DataSourceSchedulePort` | `Scheduler` | backend/app | datasource | 域内（可评估内联） |
| `DocReaderAdminPort` | `DocReaderAdminAdapter` | backend/app | auth、knowledge | 域间（解耦） |
| `DocReaderParsePort` | `DocReaderParseAdapter` | backend/app | channel、initialization、session | 域间（解耦） |
| `DocumentChunkingPort` | `DocumentChunkingAdapter` | backend/app | session | 域间（解耦） |
| `EmbedSessionGatePort` | `EmbedSessionCatalogAdapter` | backend/app | channel | 域间（解耦） |
| `EmbedSessionLifecyclePort` | `EmbedSessionCatalogAdapter` | backend/app | channel | 域间（解耦） |
| `EmbedSessionPort` | `EmbedSessionAdapter` | backend/app | channel | 域间（解耦） |
| `EmbeddingModelPort` | `EmbeddingModelAdapter` | backend/app | knowledge | 域内（可评估内联） |
| `EmbeddingPort` | `ModelRuntimeEmbeddingAdapter` | backend/model-runtime | backend/retrieval-engine、config、knowledge、memory | 跨模块（必要） |
| `EntityExtractionPort` | `EntityExtractionAdapter` | backend/model-runtime | initialization、knowledge、session | 跨模块（必要） |
| `FileProxyPort` | `FileProxyService` | backend/app | channel、knowledge、session | 域间（解耦） |
| `FileUrlPort` | `DefaultFileUrlPort` | backend/app | knowledge、session、storage | 域间（解耦） |
| `GlobalFileServicePort` | `GlobalFileServiceAdapter` | backend/app | session | 域间（解耦） |
| `GrepChunkQueryPort` | `GrepChunkQueryAdapter` | backend/app | session | 域间（解耦） |
| `HybridSearchPort` | `HybridSearchService` | backend/retrieval-engine | knowledge、session | 跨模块（必要） |
| `ImBindingPort` | `ImBindingAdapter` | backend/app | channel、customer | 域间（解耦） |
| `KnowledgeBaseBatchQueryPort` | `QaWiring` | backend/app | session | 装配点实现（不参与内联判定） |
| `KnowledgeBaseCatalogPort` | `KnowledgeBaseCatalogAdapter` | backend/app | agentmanagement | 域间（解耦） |
| `KnowledgeBaseQueryPort` | `QaWiring` | backend/app | session | 装配点实现（不参与内联判定） |
| `KnowledgeBaseReadPort` | `KnowledgeBaseReadAdapter` | backend/app | datasource、initialization、session | 域间（解耦） |
| `KnowledgeBaseWritePort` | `KnowledgeBaseWriteAdapter` | backend/app | datasource、initialization | 域间（解耦） |
| `KnowledgeBatchQueryPort` | `QaWiring` | backend/app | session | 装配点实现（不参与内联判定） |
| `KnowledgeContentWritePort` | `KnowledgeContentWriteAdapter` | backend/app | datasource、session | 域间（解耦） |
| `KnowledgeDeletePort` | `KnowledgeDeleteAdapter` | backend/app | datasource、session | 域间（解耦） |
| `KnowledgeDocumentQueryPort` | `QaWiring` | backend/app | session | 装配点实现（不参与内联判定） |
| `KnowledgeEntryReadPort` | `KnowledgeEntryReadAdapter` | backend/app | session | 域间（解耦） |
| `KnowledgeFinalizePort` | `KnowledgeFinalizeAdapter` | backend/app | knowledge | 域内（可评估内联） |
| `KnowledgeIngestLookupPort` | `KnowledgeIngestLookupAdapter` | backend/app | datasource | 域间（解耦） |
| `KnowledgeMaintenancePort` | `KnowledgeMaintenanceAdapter` | backend/app | websearch | 域间（解耦） |
| `KnowledgeQaEventPort` | `KnowledgeQaEventAdapter` | backend/app | — | 域内（可评估内联） |
| `KnowledgeReadPort` | `DocumentQueryService` | backend/app | knowledge | 域内（可评估内联） |
| `KnowledgeSpanPort` | `KnowledgeSpanAdapter` | backend/app | knowledge | 域内（可评估内联） |
| `MaxConcurrencySettingPort` | `ConcurrencyGovernor` | backend/model-runtime | auth | 跨模块（必要） |
| `McpApprovalPort` | `McpApprovalAdapter` | backend/app | channel、mcp | 域间（解耦） |
| `McpOAuthPort` | `McpOAuthSupportImpl` | backend/app | mcp | 域内（可评估内联） |
| `MemoryQueryPort` | `MemoryPipelineAdapter` | backend/app | session | 域间（解耦） |
| `MessageTranscriptPort` | `MessageTranscriptAdapter` | backend/app | memory | 域间（解耦） |
| `ModelFactoryPort` | `QaWiring` | backend/app | session | 装配点实现（不参与内联判定） |
| `OllamaAdminPort` | `OllamaService` | backend/model-runtime | model | 跨模块（必要） |
| `ParserEngineCatalogPort` | `ParserEngineCatalog` | backend/app | auth | 域间（解耦） |
| `ProviderFileStorePort` | `ProviderFileStoreAdapter` | backend/app | knowledge | 域间（解耦） |
| `ResourceCatalogPort` | `ResourceCatalogAdapter` | backend/app | knowledge、session | 域间（解耦） |
| `RiskControlConfigPort` | `RiskControlConfigService` | backend/app | session | 域间（解耦） |
| `SessionQaPort` | `SessionQaAdapter` | backend/app | channel | 域间（解耦） |
| `StorageBackendPort` | `StorageBackendPortAdapter` | backend/app | initialization、knowledge、storage | 域间（解耦） |
| `StorageConnectivityPort` | `StorageConnectivityService` | backend/app | auth、storage | 域间（解耦） |
| `SuggestedQuestionQueryPort` | `SuggestedQuestionQueryAdapter` | backend/app | agentmanagement | 域间（解耦） |
| `TenantStorageBackendPort` | `TenantStorageBackendAdapter` | backend/app | storage | 域间（解耦） |
| `TenantStorageQuotaPort` | `TenantStorageQuotaAdapter` | backend/app | auth、knowledge | 域间（解耦） |
| `TenantWebSearchConfigPort` | `QaWiring` | backend/app | session | 装配点实现（不参与内联判定） |
| `ToolRegistryPort` | `ToolRegistryPortImpl` | backend/agent-engine | backend/agent-engine、mcp | 跨模块（必要） |
| `UserLookupPort` | `UserLookupAdapter` | backend/app | agentmanagement、auth | 域间（解耦） |
| `VectorStoreEngineCatalogPort` | `VectorStoreEngineCatalog` | backend/retrieval-engine | vectorstore | 跨模块（必要） |
| `WebSearchProviderPort` | `WebSearchSupportAdapter` | backend/app | session | 域间（解耦） |
| `WebSearchRunPort` | `WebSearchBackendsAdapter` | backend/app | session | 域间（解耦） |
| `WebSearchTempStatePort` | `WebSearchSupportAdapter` | backend/app | session | 域间（解耦） |
| `WikiDedupPort` | `WikiIngestDedupService` | backend/app | knowledge | 域内（可评估内联） |
| `WikiIngestPort` | `WikiIngestService` | backend/app | knowledge | 域内（可评估内联） |
| `WikiPagePort` | `WikiPageAdapter` | backend/app | session | 域间（解耦） |
