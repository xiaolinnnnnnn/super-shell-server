package com.xiaolin.domain.shell.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * SSH 连通性探测结果。
 *
 * <p>用于「测试连接」：只验证主机可达 + 认证通过，不改连接状态、不留运行期会话。
 * 与 {@code connect} 的区别就在这两点——表单里点一下「测试」不该把列表状态改成已连接。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SshConnectionProbeVO {

    /** 是否连通且认证成功 */
    private boolean success;

    /** 握手耗时（毫秒），失败时也返回，便于判断是超时还是立刻被拒 */
    private long latencyMs;

    /** 失败原因 / 成功提示，直接展示给用户 */
    private String message;
}
