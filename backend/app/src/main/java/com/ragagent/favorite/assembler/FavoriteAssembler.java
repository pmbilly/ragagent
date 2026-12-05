package com.ragagent.favorite.assembler;

import com.ragagent.favorite.controller.vo.FavoriteRespVo;
import com.ragagent.favorite.domain.UserResourceFavorite;
import com.ragagent.framework.persistence.IdCodec;
import java.util.ArrayList;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.factory.Mappers;

/** 收藏实体到 HTTP 响应 VO 的装配（MapStruct）。 */
@Mapper
public interface FavoriteAssembler {

    FavoriteAssembler INSTANCE = Mappers.getMapper(FavoriteAssembler.class);

    /** 装配单个收藏项；{@code resourceId} 经 IdCodec 转字符串。 */
    @Mapping(target = "resourceId", qualifiedByName = "idToString")
    FavoriteRespVo toVo(UserResourceFavorite favorite);

    /** 批量装配，保持原有顺序；空列表返回空列表。 */
    default List<FavoriteRespVo> toVoList(List<UserResourceFavorite> favorites) {
        if (favorites == null) {
            return List.of();
        }
        List<FavoriteRespVo> out = new ArrayList<>(favorites.size());
        for (UserResourceFavorite favorite : favorites) {
            out.add(toVo(favorite));
        }
        return out;
    }

    /** Long id → 十进制字符串（null → 空串）。 */
    @Named("idToString")
    default String idToString(Long id) {
        return IdCodec.format(id);
    }
}
