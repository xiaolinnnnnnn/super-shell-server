package com.xiaolin.domain.shell.model.entity;

import com.xiaolin.domain.shell.model.valobj.AuthTypeEnum;
import com.xiaolin.domain.shell.model.valobj.ConnectionStatusEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * SSH连接配置实体
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SshConnectionEntity {

    private Long id;
    private String connectionId;
    private String connectionName;
    private String host;
    private Integer port;
    private String username;
    private AuthTypeEnum authType;
    private String password;
    /** 私钥文本（落库前由端口解析：路径会被读成内容） */
    private String privateKey;
    /** 私钥文件路径，仅用于界面回显；不入库列，随私钥一起打包存储 */
    private String privateKeyPath;
    /** 私钥口令，未加密的私钥为空 */
    private String privateKeyPassphrase;
    private Integer encrypted;
    private ConnectionStatusEnum status;
    private String userId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    /**
     * 校验必填字段
     */
    public void validate() {
        if (connectionName == null || connectionName.isBlank()) {
            throw new IllegalArgumentException("连接名称不能为空");
        }
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("主机地址不能为空");
        }
        if (port == null || port <= 0 || port > 65535) {
            throw new IllegalArgumentException("端口号不合法");
        }
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("用户名不能为空");
        }
    }

}
