package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.favorite.api.FavoriteCode;
import com.ragagent.favorite.dto.FavoriteResponse;
import com.ragagent.favorite.service.UserResourceFavoriteService;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.NamedInterface;

/**
 * favorite 纵向样板：闭合模块、显式空依赖、只暴露 api/dto。
 *
 * <p>与 {@link BusinessApplicationModulesTest} 的分工：那边守“17 域清单”，
 * 这边守“一个域真的不靠 OPEN、不靠整包公开就能表达边界”。</p>
 */
@Tag("slow")
class FavoriteModuleBoundaryTest {

    @Test
    @DisplayName("favorite 是闭合模块，且显式声明空依赖")
    void favoriteIsClosedWithExplicitEmptyDependencies() {
        ApplicationModule favorite = module();

        assertThat(favorite.isOpen()).isFalse();
        assertThat(favorite.getAllowedDependencies(BusinessApplicationModules.of())).isEmpty();
        assertThat(favorite.getBasePackage().getName()).isEqualTo("com.ragagent.favorite");
    }

    @Test
    @DisplayName("只暴露 api/dto 两个 Named Interface，service 保持内部")
    void exposesOnlyApiAndDto() {
        ApplicationModule favorite = module();

        Set<String> names = favorite.getNamedInterfaces().stream()
                .filter(NamedInterface::isNamed)
                .map(NamedInterface::getName)
                .collect(Collectors.toSet());
        assertThat(names).containsExactlyInAnyOrder("api", "dto");

        assertThat(favorite.isExposed(FavoriteCode.class)).isTrue();
        assertThat(favorite.isExposed(FavoriteResponse.class)).isTrue();
        assertThat(favorite.isExposed(UserResourceFavoriteService.class)).isFalse();
        assertThat(favorite.getInternalTypes()).isNotEmpty();
    }

    @Test
    @DisplayName("没有其他域引用 favorite 的内部实现")
    void favoriteHasNoIncomingInternalReference() {
        var incoming = BusinessApplicationModules.violations().getMessages().stream()
                .filter(message -> message.contains("within module 'favorite'"))
                .toList();

        assertThat(incoming).isEmpty();
    }

    private static ApplicationModule module() {
        return BusinessApplicationModules.of()
                .getModuleByName("favorite")
                .orElseThrow(() -> new AssertionError("未发现 favorite 模块"));
    }
}
