package com.xiaolin.api;

import com.xiaolin.api.dto.SyncVersionResponseDTO;
import com.xiaolin.api.response.Response;

import java.util.Map;

/**
 * 服务健康与数据版本接口
 *
 * @author xiaolin
 */
public interface ISyncApi {

    /**
     * 服务健康探针（无需登录，用于客户端启动先于后端时的连接恢复探测）
     */
    Response<Map<String, Object>> health();

    /**
     * 当前登录用户的数据版本指纹（按数据域返回，用于客户端热更新）
     */
    Response<SyncVersionResponseDTO> version();

}
