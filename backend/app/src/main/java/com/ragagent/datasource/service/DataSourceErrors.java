package com.ragagent.datasource.service;

import com.ragagent.datasource.api.DataSourceCode;
import com.ragagent.datasource.domain.connector.ConnectorException;
import com.ragagent.datasource.domain.support.DataSourceException;
import com.ragagent.framework.error.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * datasource HTTP 出口的上游异常映射：已带业务码的异常原样上抛；连接器按类型
 * 归一为固定诊断；其余收敛为稳定文案，原始异常只进日志。
 *
 * <p>连接/凭据错误不得把上游原文透给用户，凭据值也不进模板参数。</p>
 */
public final class DataSourceErrors {

    private static final Logger log = LoggerFactory.getLogger(DataSourceErrors.class);

    private DataSourceErrors() {
    }

    /** 把一次用例执行的上游异常翻译为对外业务码异常。 */
    public static BizException failure(RuntimeException e) {
        if (e instanceof BizException biz) {
            return biz;
        }
        if (e instanceof DataSourceException ds && ds.code() != null) {
            return BizException.of(ds.code(), ds.code().httpStatus());
        }
        ConnectorException.NotFound notFound =
                (ConnectorException.NotFound) ConnectorException.find(e, ConnectorException.NotFound.class);
        if (notFound != null) {
            return BizException.of(DataSourceCode.CONNECTOR_TYPE_NOT_FOUND, 400);
        }
        ConnectorException.InvalidConfig config =
                (ConnectorException.InvalidConfig) ConnectorException.find(
                        e, ConnectorException.InvalidConfig.class);
        if (config != null) {
            return config.detail().isEmpty()
                    ? BizException.of(DataSourceCode.CONNECTOR_CONFIG_INVALID_BARE, 400)
                    : BizException.of(DataSourceCode.CONNECTOR_CONFIG_INVALID, 400, config.detail());
        }
        ConnectorException.InvalidCredentials credentials =
                (ConnectorException.InvalidCredentials) ConnectorException.find(
                        e, ConnectorException.InvalidCredentials.class);
        if (credentials != null) {
            return credentials.detail().isEmpty()
                    ? BizException.of(DataSourceCode.CONNECTOR_CREDENTIALS_INVALID_BARE, 400)
                    : BizException.of(DataSourceCode.CONNECTOR_CREDENTIALS_INVALID, 400,
                            credentials.detail());
        }
        ConnectorException.ResourceNotFound resource =
                (ConnectorException.ResourceNotFound) ConnectorException.find(
                        e, ConnectorException.ResourceNotFound.class);
        if (resource != null) {
            return BizException.of(DataSourceCode.CONNECTOR_RESOURCE_NOT_FOUND, 400, resource.path());
        }
        if (e instanceof DataSourceException.NotFoundException) {
            return BizException.of(DataSourceCode.DATA_SOURCE_NOT_FOUND, 404);
        }
        log.warn("[datasource] request failed", e);
        return BizException.of(DataSourceCode.OPERATION_FAILED, 400);
    }
}
