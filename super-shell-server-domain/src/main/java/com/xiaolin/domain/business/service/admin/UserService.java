package com.xiaolin.domain.business.service.admin;

import com.xiaolin.domain.agent.service.IChatService;
import com.xiaolin.domain.agent.service.IAgentConfigService;
import com.xiaolin.domain.agent.service.IDynamicAgentRegistry;
import com.xiaolin.domain.business.adapter.repository.IUserRepository;
import com.xiaolin.domain.business.model.entity.SysUserEntity;
import com.xiaolin.domain.business.service.IUserService;
import com.xiaolin.domain.shell.adapter.port.ISshSessionPort;
import com.xiaolin.domain.shell.adapter.repository.ISshConnectionRepository;
import com.xiaolin.domain.shell.model.entity.SshConnectionEntity;
import com.xiaolin.domain.shell.service.ISshTerminalService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 用户领域服务实现（本地账号镜像的引导与运行期资源回收）
 *
 * @author xiaolin
 */
@Slf4j
@Service
public class UserService implements IUserService {

    @Resource
    private IUserRepository userRepository;

    @Resource
    private IAgentConfigService agentConfigService;

    @Resource
    private ISshConnectionRepository sshConnectionRepository;

    @Resource
    private ISshSessionPort sshSessionPort;

    @Resource
    private ISshTerminalService sshTerminalService;

    @Resource
    private IChatService chatService;

    @Resource
    private IDynamicAgentRegistry dynamicAgentRegistry;

    @Override
    public void bootstrap() {
        // 存量数据迁移（幂等）：user_id='default' 归已有账号（优先历史 admin，其次最早账号）；新装环境延迟到首个账号创建时
        List<SysUserEntity> users = userRepository.queryList();
        if (!users.isEmpty()) {
            SysUserEntity target = users.stream()
                    .filter(item -> "admin".equals(item.getUsername()))
                    .findFirst()
                    .orElse(users.get(0));
            int migrated = userRepository.migrateLegacyDefaultData(target.getUserId());
            if (migrated > 0) {
                log.info("已将 user_id=default 的存量数据迁移到账号 userId={}，共 {} 行", target.getUserId(), migrated);
            }
        }

        // 为缺失内置智能体配置的用户补建（幂等）
        for (SysUserEntity user : users) {
            agentConfigService.ensureDefault(user.getUserId());
        }
    }

    @Override
    public SysUserEntity getUser(String userId) {
        if (StringUtils.isBlank(userId)) {
            throw new IllegalArgumentException("用户ID不能为空");
        }
        SysUserEntity user = userRepository.queryByUserId(userId);
        if (user == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }
        return user;
    }

    @Override
    public void releaseRuntimeResources(String userId) {
        if (StringUtils.isBlank(userId)) {
            return;
        }

        // 1. 关闭该用户全部终端会话并断开 SSH 连接
        List<SshConnectionEntity> connections = sshConnectionRepository.queryConnectionListByUserId(userId);
        if (connections != null) {
            for (SshConnectionEntity connection : connections) {
                String connectionId = connection.getConnectionId();
                try {
                    sshTerminalService.closeTerminalsByConnection(connectionId);
                } catch (Exception e) {
                    log.warn("回收运行期资源时关闭终端会话失败 connectionId={} error={}", connectionId, e.getMessage());
                }
                try {
                    sshSessionPort.disconnect(connectionId);
                } catch (Exception e) {
                    log.warn("回收运行期资源时断开 SSH 会话失败 connectionId={} error={}", connectionId, e.getMessage());
                }
            }
        }

        // 2. 清理对话运行态（ADK 内存会话、轮次、上下文/里程碑/工具结果缓存、会话与终端绑定），不删库中数据
        try {
            chatService.releaseUserRuntimeState(userId);
        } catch (Exception e) {
            log.warn("回收对话运行态失败 userId={} error={}", userId, e.getMessage());
        }

        // 3. 回收运行时智能体 Bean
        try {
            dynamicAgentRegistry.evictByUser(userId);
        } catch (Exception e) {
            log.warn("回收运行时智能体失败 userId={} error={}", userId, e.getMessage());
        }

        log.info("已回收用户运行期资源 userId={}", userId);
    }

}
