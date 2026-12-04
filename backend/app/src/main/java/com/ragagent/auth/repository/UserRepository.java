package com.ragagent.auth.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.ragagent.auth.domain.User;
import com.ragagent.auth.mapper.UserMapper;
import com.ragagent.framework.persistence.IgnoreTenant;
import com.ragagent.framework.persistence.PageRequests;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Repository;

/** 用户仓储：按 id / 邮箱 / 用户名 / 租户查询，整行写回、插入与指针清理。 */
@Repository
public class UserRepository {

    private final UserMapper mapper;

    public UserRepository(UserMapper mapper) {
        this.mapper = mapper;
    }

    /** 按 id 取未软删的用户（不存在返回 null）。 */
    @IgnoreTenant(purpose = "登录/刷新按 id 读全局身份")
    public User findById(Long userId) {
        return mapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getId, userId)
                .isNull(User::getDeletedAt)
                .last("LIMIT 1"));
    }

    /** 按邮箱取未软删的用户（id 升序取第一条）；大小写不敏感，与注册侧的归一一致。 */
    @IgnoreTenant(purpose = "登录按邮箱读全局身份")
    public User findByEmail(String email) {
        String normalized = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        return mapper.selectOne(new LambdaQueryWrapper<User>()
                .apply("LOWER(email) = {0}", normalized)
                .isNull(User::getDeletedAt)
                .orderByAsc(User::getId)
                .last("LIMIT 1"));
    }

    /** 按用户名取未软删的用户（id 升序取第一条）。 */
    @IgnoreTenant(purpose = "登录按用户名读全局身份")
    public User findByUsername(String username) {
        return mapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, username)
                .isNull(User::getDeletedAt)
                .orderByAsc(User::getId)
                .last("LIMIT 1"));
    }

    /** 取租户内 created_at 最早的用户（API Key 认证的身份兜底用）。 */
    @IgnoreTenant(purpose = "home 工作空间身份选择（历史语义）")
    public User findByTenantIdFirst(long tenantId) {
        return mapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getTenantId, tenantId)
                .isNull(User::getDeletedAt)
                .orderByAsc(User::getCreatedAt)
                .last("LIMIT 1"));
    }

    /** 批量按 id 查未软删的用户。 */
    @IgnoreTenant(purpose = "按 id 集合批量读全局身份")
    public List<User> listByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<User>()
                .in(User::getId, ids)
                .isNull(User::getDeletedAt));
    }

    /** 按邮箱/用户名模糊匹配，只取 id（LIKE 由 SQL 的 LOWER 比较完成）。 */
    @IgnoreTenant(purpose = "管理面按关键字查成员候选")
    public List<Long> listIdsByKeyword(String like) {
        LambdaQueryWrapper<User> w = new LambdaQueryWrapper<User>()
                .select(User::getId)
                .isNull(User::getDeletedAt)
                .apply("(LOWER(email) LIKE LOWER({0}) OR LOWER(username) LIKE LOWER({1}))", like, like);
        List<Long> ids = new ArrayList<>();
        for (User u : mapper.selectList(w)) {
            ids.add(u.getId());
        }
        return ids;
    }

    @IgnoreTenant(purpose = "注册写全局身份")
    public void insert(User user) {
        mapper.insert(user);
    }

    /** 管理端：系统管理员总数（全局身份表，不走租户过滤）。 */
    @IgnoreTenant(purpose = "管理端系统管理员计数")
    public long countSystemAdmins() {
        Long total = mapper.selectCount(new LambdaQueryWrapper<User>()
                .eq(User::isIsSystemAdmin, true)
                .isNull(User::getDeletedAt));
        return total == null ? 0 : total;
    }

    /** 管理端：系统管理员分页列表（created_at DESC, id ASC）。 */
    @IgnoreTenant(purpose = "管理端系统管理员列表")
    public List<User> listSystemAdmins(int offset, int limit) {
        return mapper.selectList(PageRequests.atOffset(offset, limit),
                new LambdaQueryWrapper<User>()
                        .eq(User::isIsSystemAdmin, true)
                        .isNull(User::getDeletedAt)
                        .orderByDesc(User::getCreatedAt)
                        .orderByAsc(User::getId));
    }

    /**
     * 插入 tenantless 用户：省略 {@code tenant_id} 列（落 SQL NULL）。
     *
     * <p>写 0 会违反 {@code fk_users_tenant}，所以不能走普通 insert 再把 0 当"无租户"。</p>
     */
    @IgnoreTenant(purpose = "注册（无空间）写全局身份")
    public void insertTenantless(User user) {
        mapper.insertTenantless(user);
    }

    @IgnoreTenant(purpose = "用户资料/密码写全局身份")
    public void updateById(User user) {
        mapper.updateById(user);
    }

    /** 把 {@code tenant_id} 显式写成 SQL NULL（FK 不认 0）。 */
    @IgnoreTenant(purpose = "成员移除时清 home 元数据")
    public void clearTenantId(Long userId) {
        mapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .set(User::getTenantId, null));
    }

    /** 把 {@code tenant_id} 与 {@code updated_at} 一起显式写回（恢复 tenantless 身份）。 */
    @IgnoreTenant(purpose = "成员移除回退为 tenantless")
    public void restoreTenantless(Long userId, OffsetDateTime updatedAt) {
        mapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .set(User::getTenantId, null)
                .set(User::getUpdatedAt, updatedAt));
    }

    @IgnoreTenant(purpose = "删除全局身份")
    public void deleteById(Long userId) {
        mapper.deleteById(userId);
    }
}
