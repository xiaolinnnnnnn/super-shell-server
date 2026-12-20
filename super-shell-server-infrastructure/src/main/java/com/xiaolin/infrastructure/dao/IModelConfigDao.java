package com.xiaolin.infrastructure.dao;

import com.xiaolin.infrastructure.dao.po.ModelConfigPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 用户模型配置 MyBatis DAO 接口（对应 model_config 表）
 *
 * @author xiaolin
 */
@Mapper
public interface IModelConfigDao {

    List<ModelConfigPO> queryByUserId(@Param("userId") String userId);

    ModelConfigPO queryByIdAndUserId(@Param("id") Long id, @Param("userId") String userId);

    int insert(ModelConfigPO po);

    int update(ModelConfigPO po);

    int softDelete(@Param("id") Long id, @Param("userId") String userId);

}
