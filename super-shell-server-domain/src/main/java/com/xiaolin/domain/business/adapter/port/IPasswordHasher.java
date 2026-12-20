package com.xiaolin.domain.business.adapter.port;

/**
 * 密码哈希端口（领域层定义，基础设施层实现）
 *
 * @author xiaolin
 */
public interface IPasswordHasher {

    /**
     * 生成密码哈希
     */
    String encode(String rawPassword);

    /**
     * 校验原始密码与哈希是否匹配
     */
    boolean matches(String rawPassword, String encodedPassword);

}
