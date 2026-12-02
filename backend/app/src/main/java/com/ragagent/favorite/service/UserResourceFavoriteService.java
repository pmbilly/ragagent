package com.ragagent.favorite.service;

import com.ragagent.favorite.api.FavoriteCode;
import com.ragagent.favorite.domain.UserResourceFavorite;
import com.ragagent.favorite.repository.UserResourceFavoriteRepository;
import com.ragagent.framework.error.BizException;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 收藏 service。
 *
 * <p>刻意保持薄：收藏是非业务动作，不进审计、无跨聚合副作用；
 * service 只做输入校验（类型白名单 + 非空 id），错误文案固定为：</p>
 * <pre>
 *   ErrFavoriteInvalidType → "invalid favorite resource type"
 *   ErrFavoriteEmptyID     → "favorite resource id is required"
 * </pre>
 * <p>这两类校验失败映射为 400，其余错误 500。仓库层错误直接抛
 * （DataAccessException），由全局兜底成 500。</p>
 */
@Service
public class UserResourceFavoriteService {

    private final UserResourceFavoriteRepository repo;

    public UserResourceFavoriteService(UserResourceFavoriteRepository repo) {
        this.repo = repo;
    }

    /** 类型必须命中白名单，否则 400。 */
    public List<UserResourceFavorite> list(String userId, Long tenantId, String resourceType) {
        requireValidType(resourceType);
        return repo.list(userId, tenantId, resourceType);
    }

    /** 先校验再插入（已存在则幂等跳过，不报错）。 */
    public void add(String userId, Long tenantId, String resourceType, Long resourceId) {
        requireValidType(resourceType);
        requireNonEmptyId(resourceId);
        if (repo.find(userId, tenantId, resourceType, resourceId) != null) {
            return;
        }
        UserResourceFavorite favorite = new UserResourceFavorite();
        favorite.setUserId(userId);
        favorite.setTenantId(tenantId);
        favorite.setResourceType(resourceType);
        favorite.setResourceId(resourceId);
        favorite.setCreatedAt(OffsetDateTime.now());
        repo.insert(favorite);
    }

    /**
     * 删不存在的行不报错（repo 返回 0）——幽灵删除同样按成功处理，接口返回 204
     * （契约金片钉住）。
     */
    public void remove(String userId, Long tenantId, String resourceType, Long resourceId) {
        requireValidType(resourceType);
        requireNonEmptyId(resourceId);
        repo.delete(userId, tenantId, resourceType, resourceId);
    }

    /** 类型白名单（供 HTTP 边界在解析 id 前保持"先校验类型"的顺序）。 */
    public static boolean isValidType(String resourceType) {
        return UserResourceFavorite.isValidResourceType(resourceType);
    }

    private static void requireValidType(String resourceType) {
        if (!UserResourceFavorite.isValidResourceType(resourceType)) {
            throw BizException.of(FavoriteCode.INVALID_RESOURCE_TYPE, 400);
        }
    }

    private static void requireNonEmptyId(Long resourceId) {
        if (resourceId == null) {
            throw BizException.of(FavoriteCode.RESOURCE_ID_REQUIRED, 400);
        }
    }
}
