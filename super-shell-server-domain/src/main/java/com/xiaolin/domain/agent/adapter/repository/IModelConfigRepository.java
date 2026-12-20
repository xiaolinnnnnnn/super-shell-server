package com.xiaolin.domain.agent.adapter.repository;

import com.xiaolin.domain.agent.model.entity.ModelConfigEntity;

import java.util.List;

/**
 * 用户模型配置仓储接口（领域层定义，基础设施层实现）
 *
 * @author xiaolin
 */
public interface IModelConfigRepository {

    /**
     * 查询用户全部未删除的模型配置（按更新时间倒序）
     */
    List<ModelConfigEntity> queryByUserId(String userId);

    /**
     * 按 id + 归属用户查询未删除的模型配置
     */
    ModelConfigEntity queryByIdAndUserId(Long id, String userId);

    ModelConfigEntity insert(ModelConfigEntity entity);

    void update(ModelConfigEntity entity);

    void softDelete(Long id, String userId);

}
