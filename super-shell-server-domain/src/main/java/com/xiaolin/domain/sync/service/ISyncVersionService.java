package com.xiaolin.domain.sync.service;

import com.xiaolin.domain.sync.model.valobj.DataVersion;

/**
 * 数据版本服务
 *
 * @author xiaolin
 */
public interface ISyncVersionService {

    /**
     * 查询当前用户的数据版本（分域指纹 + 总版本）
     *
     * @param userId 用户ID
     * @return 数据版本
     */
    DataVersion queryVersion(String userId);

}
