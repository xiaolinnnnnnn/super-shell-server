package com.xiaolin.infrastructure.security;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/**
 * 模型配置 api_key 加解密：复用 {@link PasswordEncryptor} 的 AES-256-GCM 与 SUPER_SHELL_SECRET_KEY
 *
 * @author xiaolin
 */
@Slf4j
@Component
public class ApiKeyEncryptor {

    private final PasswordEncryptor passwordEncryptor = new PasswordEncryptor();

    /**
     * 明文 → 密文（空值原样返回）
     */
    public String encrypt(String plainApiKey) {
        if (StringUtils.isBlank(plainApiKey)) {
            return plainApiKey;
        }
        return passwordEncryptor.encrypt(plainApiKey);
    }

    /**
     * 密文 → 明文（空值原样返回；解不开时按原文返回并记日志，避免历史脏数据导致功能不可用）
     */
    public String decrypt(String storedApiKey) {
        if (StringUtils.isBlank(storedApiKey)) {
            return storedApiKey;
        }
        try {
            return passwordEncryptor.decrypt(storedApiKey);
        } catch (Exception e) {
            log.warn("模型密钥解密失败，按原文处理 error={}", e.getMessage());
            return storedApiKey;
        }
    }

}
