package com.xiaolin.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 用户数据版本指纹投影：SSH 连接与高级配置（对应 ssh_connection / ssh_connection_config）
 *
 * <p>不包含运行态状态与更新时间，避免连接状态变化触发无意义刷新；
 * 凭据只暴露「是否已配置」标记。
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SyncSshConnectionPO {

    private String connectionId;

    private String connectionName;

    private String host;

    private Integer port;

    private String username;

    private Integer authType;

    private Integer hasPassword;

    private Integer hasPrivateKey;

    private Integer connectTimeout;

    private Integer keepaliveInterval;

    private String startupCommand;

    private Integer compression;

    private Integer strictHostKeyCheck;

}
