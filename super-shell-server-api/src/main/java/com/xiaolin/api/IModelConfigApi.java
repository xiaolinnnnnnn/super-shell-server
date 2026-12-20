package com.xiaolin.api;

import com.xiaolin.api.dto.ModelConfigRequestDTO;
import com.xiaolin.api.dto.ModelConfigResponseDTO;
import com.xiaolin.api.response.Response;

import java.util.List;

/**
 * 模型配置接口（用户级，按当前登录用户隔离）
 *
 * @author xiaolin
 */
public interface IModelConfigApi {

    /**
     * 当前用户的模型配置列表（apiKey 掩码返回）
     */
    Response<List<ModelConfigResponseDTO>> list();

    /**
     * 新增或更新模型配置（更新时 apiKey 留空保留原值）
     */
    Response<ModelConfigResponseDTO> save(ModelConfigRequestDTO requestDTO);

    /**
     * 删除模型配置
     */
    Response<Void> delete(Long id);

    /**
     * 查看明文密钥（编辑弹窗回显专用）
     */
    Response<String> reveal(Long id);

    /**
     * 连通性测试（真实发一次补全请求）
     */
    Response<String> test(ModelConfigRequestDTO requestDTO);

}
