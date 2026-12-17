package com.xiaolin.domain.shell.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * SSH 认证信息（密码 / 私钥二选一）。
 *
 * <p>{@code privateKey} 既可能是私钥文本，也可能是私钥文件路径——
 * 由基础设施层统一解析（{@code SshPrivateKeyResolver}），领域层不关心来源。
 * 这样前端「粘贴私钥」「填绝对路径」「上传文件」三种方式共用一条链路。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SshAuthVO {

    /** 登录密码（密码认证时使用） */
    private String password;

    /** 私钥文本，或私钥文件绝对路径（支持 ~ 展开） */
    private String privateKey;

    /** 私钥口令；私钥未加密时为空 */
    private String passphrase;

    /** 是否提供了私钥（用于「密钥登录」分支判断） */
    public boolean hasPrivateKey() {
        return privateKey != null && !privateKey.isBlank();
    }

    /** 是否提供了密码 */
    public boolean hasPassword() {
        return password != null && !password.isBlank();
    }
}
