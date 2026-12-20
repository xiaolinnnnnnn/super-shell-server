package com.xiaolin.infrastructure.dao;

import com.xiaolin.infrastructure.dao.po.SysAuthTokenPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 登录态 token MyBatis DAO 接口（对应 sys_auth_token 表，供 MySqlSaTokenDao 使用）
 *
 * @author xiaolin
 */
@Mapper
public interface ISysAuthTokenDao {

    SysAuthTokenPO queryByKey(@Param("tokenKey") String tokenKey);

    /**
     * 写入或覆盖（token_key 唯一键冲突时更新值与过期时间）
     */
    int upsert(@Param("tokenKey") String tokenKey,
               @Param("tokenValue") String tokenValue,
               @Param("expireAt") LocalDateTime expireAt);

    /**
     * 只更新值，不动过期时间
     */
    int updateValue(@Param("tokenKey") String tokenKey, @Param("tokenValue") String tokenValue);

    /**
     * 只更新过期时间
     */
    int updateExpire(@Param("tokenKey") String tokenKey, @Param("expireAt") LocalDateTime expireAt);

    int deleteByKey(@Param("tokenKey") String tokenKey);

    int deleteExpired();

}
