package com.xiaolin.domain.shell.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * SSH连接高级配置实体
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SshConnectionConfigEntity {

    private Long id;
    private String connectionId;
    private Integer connectTimeout;
    private Integer keepaliveInterval;
    private String startupCommand;
    private Boolean compression;
    private Boolean strictHostKeyCheck;
    private String knownHosts;
    private LocalDateTime updatedAt;

    /**
     * 设置默认值
     */
    public SshConnectionConfigEntity withDefaults() {
        if (connectTimeout == null) connectTimeout = 10;
        if (keepaliveInterval == null) keepaliveInterval = 60;
        if (compression == null) compression = false;
        /*
         * 默认关闭严格主机密钥校验：
         * 之前默认 true，而服务端从来没有维护 known_hosts，
         * 结果「新建连接 → 连接」永远报 reject HostKey，用户只会看到一句「连接失败」。
         * 需要更严格时可在表单里显式打开。
         */
        if (strictHostKeyCheck == null) strictHostKeyCheck = false;
        return this;
    }

}
