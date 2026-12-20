package com.xiaolin.infrastructure.adapter.repository;

import cn.dev33.satoken.dao.auto.SaTokenDaoByObjectFollowString;
import com.xiaolin.infrastructure.dao.ISysAuthTokenDao;
import com.xiaolin.infrastructure.dao.po.SysAuthTokenPO;
import jakarta.annotation.Resource;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sa-Token 持久层实现：token 落 MySQL（sys_auth_token），后端重启后登录态不丢失
 *
 * <p>只实现字符串读写，对象 / SaSession 读写由 {@link SaTokenDaoByObjectFollowString}
 * 通过 Sa-Token 的序列化模板委托到字符串读写。
 *
 * @author xiaolin
 */
@Slf4j
@Component
public class SaTokenRepository implements SaTokenDaoByObjectFollowString {

    @Resource
    private ISysAuthTokenDao sysAuthTokenDao;

    @Override
    public String get(String key) {
        SysAuthTokenPO po = sysAuthTokenDao.queryByKey(key);
        if (po == null) {
            return null;
        }
        if (isExpired(po)) {
            sysAuthTokenDao.deleteByKey(key);
            return null;
        }
        return po.getTokenValue();
    }

    @Override
    public void set(String key, String value, long timeout) {
        // 值=0 或 <=-2 时不存储；-1 表示永不过期
        if (timeout == 0 || timeout <= -2) {
            return;
        }
        LocalDateTime expireAt = timeout > 0 ? LocalDateTime.now().plusSeconds(timeout) : null;
        sysAuthTokenDao.upsert(key, value, expireAt);
    }

    @Override
    public void update(String key, String value) {
        sysAuthTokenDao.updateValue(key, value);
    }

    @Override
    public void delete(String key) {
        sysAuthTokenDao.deleteByKey(key);
    }

    @Override
    public long getTimeout(String key) {
        SysAuthTokenPO po = sysAuthTokenDao.queryByKey(key);
        if (po == null) {
            return NOT_VALUE_EXPIRE;
        }
        if (po.getExpireAt() == null) {
            return NEVER_EXPIRE;
        }
        long remaining = Duration.between(LocalDateTime.now(), po.getExpireAt()).getSeconds();
        if (remaining <= 0) {
            sysAuthTokenDao.deleteByKey(key);
            return NOT_VALUE_EXPIRE;
        }
        return remaining;
    }

    @Override
    public void updateTimeout(String key, long timeout) {
        if (timeout == 0 || timeout <= -2) {
            sysAuthTokenDao.deleteByKey(key);
            return;
        }
        LocalDateTime expireAt = timeout > 0 ? LocalDateTime.now().plusSeconds(timeout) : null;
        sysAuthTokenDao.updateExpire(key, expireAt);
    }

    @Override
    public List<String> searchData(String prefix, String keyword, int start, int size, boolean sortType) {
        // 本地单机场景不需要按 key 检索，返回空列表
        return List.of();
    }

    /**
     * 定时清理已过期的 token 行（每 10 分钟一次）
     */
    @Scheduled(fixedDelay = 600_000L)
    public void cleanupExpired() {
        try {
            int deleted = sysAuthTokenDao.deleteExpired();
            if (deleted > 0) {
                log.debug("清理过期登录态 token 行数={}", deleted);
            }
        } catch (Exception e) {
            log.warn("清理过期登录态 token 失败 error={}", e.getMessage());
        }
    }

    private boolean isExpired(SysAuthTokenPO po) {
        return po.getExpireAt() != null && !po.getExpireAt().isAfter(LocalDateTime.now());
    }

}
