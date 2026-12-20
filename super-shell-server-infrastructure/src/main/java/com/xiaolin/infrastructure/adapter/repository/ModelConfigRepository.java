package com.xiaolin.infrastructure.adapter.repository;

import com.xiaolin.domain.agent.adapter.repository.IModelConfigRepository;
import com.xiaolin.domain.agent.model.entity.ModelConfigEntity;
import com.xiaolin.infrastructure.dao.IModelConfigDao;
import com.xiaolin.infrastructure.dao.po.ModelConfigPO;
import com.xiaolin.infrastructure.security.ApiKeyEncryptor;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 用户模型配置仓储实现（api_key 在此加解密，领域层只看到明文）
 *
 * @author xiaolin
 */
@Repository
public class ModelConfigRepository implements IModelConfigRepository {

    @Resource
    private IModelConfigDao modelConfigDao;

    @Resource
    private ApiKeyEncryptor apiKeyEncryptor;

    @Override
    public List<ModelConfigEntity> queryByUserId(String userId) {
        List<ModelConfigPO> list = modelConfigDao.queryByUserId(userId);
        return list == null ? List.of() : list.stream().map(this::toEntity).collect(Collectors.toList());
    }

    @Override
    public ModelConfigEntity queryByIdAndUserId(Long id, String userId) {
        if (id == null || userId == null) {
            return null;
        }
        ModelConfigPO po = modelConfigDao.queryByIdAndUserId(id, userId);
        return po == null ? null : toEntity(po);
    }

    @Override
    public ModelConfigEntity insert(ModelConfigEntity entity) {
        ModelConfigPO po = toPO(entity);
        modelConfigDao.insert(po);
        return queryByIdAndUserId(po.getId(), entity.getUserId());
    }

    @Override
    public void update(ModelConfigEntity entity) {
        modelConfigDao.update(toPO(entity));
    }

    @Override
    public void softDelete(Long id, String userId) {
        modelConfigDao.softDelete(id, userId);
    }

    private ModelConfigEntity toEntity(ModelConfigPO po) {
        return ModelConfigEntity.builder()
                .id(po.getId())
                .userId(po.getUserId())
                .name(po.getName())
                .baseUrl(po.getBaseUrl())
                .apiKey(apiKeyEncryptor.decrypt(po.getApiKey()))
                .modelName(po.getModelName())
                .completionsPath(po.getCompletionsPath())
                .reasoningEffort(po.getReasoningEffort())
                .deleted(po.getDeleted())
                .createdAt(po.getCreatedAt())
                .updatedAt(po.getUpdatedAt())
                .build();
    }

    private ModelConfigPO toPO(ModelConfigEntity entity) {
        return ModelConfigPO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .name(entity.getName())
                .baseUrl(entity.getBaseUrl())
                .apiKey(apiKeyEncryptor.encrypt(entity.getApiKey()))
                .modelName(entity.getModelName())
                .completionsPath(entity.getCompletionsPath())
                .reasoningEffort(entity.getReasoningEffort())
                .deleted(entity.getDeleted() == null ? 0 : entity.getDeleted())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

}
