package com.xiaolin.domain.agent.service;

import com.xiaolin.domain.agent.model.entity.ModelConfigEntity;
import java.util.List;

/**
 * 模型配置领域服务接口（用户级）
 *
 * @author xiaolin
 */
public interface IModelConfigService {

    /**
     * 列出模型列表
     */
    List<ModelConfigEntity> list(String userId);

    /**
     * 新增或更新模型配置（id 为空新增，非空更新；更新时 apiKey 为空保留原值）
     */
    ModelConfigEntity save(String userId, ModelConfigEntity request);

    /**
     * 删除模型配置（软删；若被智能体绑定则改绑或置空）
     */
    void delete(String userId, Long id);

    /**
     * 查看明文密钥
     */
    String revealApiKey(String userId, Long id);

    /**
     * 连通性测试
     */
    String test(String userId, ModelConfigEntity request);

}
