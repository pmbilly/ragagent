package com.ragagent.datasource.service;

import com.ragagent.datasource.domain.DataSource;
import com.ragagent.datasource.dto.DataSourceOwnership;
import com.ragagent.datasource.dto.DataSourceRequest;
import com.ragagent.datasource.dto.DataSourceResponse;
import com.ragagent.datasource.dto.ResourceResponse;
import com.ragagent.datasource.dto.SyncLogResponse;
import com.ragagent.framework.persistence.IdCodec;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** 数据源控制面读模型：把实体装配/映射收在这里，控制器只拿响应 DTO。 */
@Service
public class DataSourceReadService {

    private final DataSourceService dataSourceService;

    public DataSourceReadService(DataSourceService dataSourceService) {
        this.dataSourceService = dataSourceService;
    }

    public DataSourceResponse create(DataSourceRequest request, long tenantId) {
        DataSource ds = toEntity(request);
        ds.setTenantId(tenantId);
        return DataSourceResponse.from(dataSourceService.createDataSource(ds));
    }

    public DataSourceResponse get(String id) {
        return DataSourceResponse.from(dataSourceService.getDataSource(id));
    }

    public List<DataSourceResponse> list(String kbId) {
        return dataSourceService.listDataSources(kbId).stream()
                .map(DataSourceResponse::from).toList();
    }

    public DataSourceResponse update(String id, DataSourceRequest request, long tenantId, String kbId) {
        DataSource ds = toEntity(request);
        ds.setId(IdCodec.required(id, "id"));
        ds.setTenantId(tenantId);
        ds.setKnowledgeBaseId(IdCodec.optional(kbId, "knowledgeBaseId"));
        return DataSourceResponse.from(dataSourceService.updateDataSource(ds));
    }

    public DataSourceOwnership ownership(String id) {
        var ds = dataSourceService.getDataSource(id);
        return ds == null ? null
                : new DataSourceOwnership(
                        IdCodec.format(ds.getId()), IdCodec.format(ds.getKnowledgeBaseId()));
    }

    public boolean updateCredentials(String id, Map<String, Object> credentials) {
        var updated = dataSourceService.updateDataSourceCredentials(id, credentials);
        try {
            var parsed = updated.parseConfig();
            return parsed != null && parsed.hasConfiguredCredentials(updated.getType());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public List<ResourceResponse> resources(String dsId, String parentId) {
        var resources = dataSourceService.listAvailableResources(dsId, parentId);
        return resources == null ? List.of()
                : resources.stream().map(ResourceResponse::from).toList();
    }

    public SyncLogResponse manualSync(String dsId) {
        return SyncLogResponse.from(dataSourceService.manualSync(dsId));
    }

    public List<SyncLogResponse> syncLogs(String dsId, int limit, int offset) {
        var logs = dataSourceService.getSyncLogs(dsId, limit, offset);
        return logs == null ? List.of() : logs.stream().map(SyncLogResponse::from).toList();
    }

    public SyncLogResponse syncLog(String logId) {
        return SyncLogResponse.from(dataSourceService.getSyncLog(logId));
    }

    private static DataSource toEntity(DataSourceRequest request) {
        DataSource ds = new DataSource();
        ds.setName(request.name());
        ds.setType(request.type());
        ds.setKnowledgeBaseId(IdCodec.optional(request.knowledgeBaseId(), "knowledgeBaseId"));
        ds.setConfig(request.config());
        ds.setSyncSchedule(request.syncSchedule());
        ds.setSyncMode(request.syncMode());
        ds.setStatus(request.status());
        ds.setConflictStrategy(request.conflictStrategy());
        ds.setSyncDeletions(request.syncDeletions());
        ds.setErrorMessage(request.errorMessage());
        ds.setSyncLogRetentionDays(
                request.syncLogRetentionDays() == null ? 0 : request.syncLogRetentionDays());
        return ds;
    }
}
