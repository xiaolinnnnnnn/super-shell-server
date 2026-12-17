package com.xiaolin.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * SSH连接响应DTO
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SshConnectionResponseDTO {

    /** 连接ID */
    private String connectionId;

    /** 连接名称 */
    private String connectionName;

    /** 主机地址 */
    private String host;

    /** 端口号 */
    private Integer port;

    /** 用户名 */
    private String username;

    /** 认证类型: 1-密码, 2-私钥 */
    private Integer authType;

    /** 连接状态: 0-未连接, 1-已连接, 2-连接中, 3-连接失败 */
    private Integer status;

    /** 是否加密 */
    private Integer encrypted;

    /** 私钥文件路径（用于表单回显；私钥内容不回传前端） */
    private String privateKeyPath;

    /** 是否已保存私钥（密钥认证时用来提示「已配置，可留空」） */
    private Boolean hasPrivateKey;

    /** 是否已保存密码（密码认证时用来提示「已配置，可留空」） */
    private Boolean hasPassword;

    /** 用户ID */
    private String userId;

    /** 创建时间 */
    private String createdAt;

    /** 更新时间 */
    private String updatedAt;

}
