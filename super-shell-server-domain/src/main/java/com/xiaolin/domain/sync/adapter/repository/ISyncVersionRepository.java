package com.xiaolin.domain.sync.adapter.repository;

import java.util.Map;

/**
 * 用户数据版本仓储
 *
 * @author xiaolin
 */
public interface ISyncVersionRepository {

    /**
     * 计算当前用户各数据域的内容指纹
     *
     * @param userId 用户ID
     * @return 数据域 → 指纹
     */
    Map<String, String> querySections(String userId);

}
