package com.xiaolin.infrastructure.adapter.repository;

import com.xiaolin.domain.business.adapter.repository.IUserRepository;
import com.xiaolin.domain.business.model.entity.SysUserEntity;
import com.xiaolin.infrastructure.dao.ISysUserDao;
import com.xiaolin.infrastructure.dao.IUserDataMaintenanceDao;
import com.xiaolin.infrastructure.dao.po.SysUserPO;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 用户仓储实现
 *
 * @author xiaolin
 */
@Repository
public class SysUserRepository implements IUserRepository {

    @Resource
    private ISysUserDao sysUserDao;

    @Resource
    private IUserDataMaintenanceDao userDataMaintenanceDao;

    @Override
    public void insert(SysUserEntity user) {
        sysUserDao.insert(SysUserPO.builder()
                .userId(user.getUserId())
                .username(user.getUsername())
                .password(user.getPassword())
                .nickname(user.getNickname())
                .role(user.getRole())
                .status(user.getStatus())
                .cloudUid(user.getCloudUid())
                .cloudBoundAt(user.getCloudBoundAt())
                .build());
    }

    @Override
    public SysUserEntity queryByUserId(String userId) {
        return toEntity(sysUserDao.queryByUserId(userId));
    }

    @Override
    public SysUserEntity queryByUsername(String username) {
        return toEntity(sysUserDao.queryByUsername(username));
    }

    @Override
    public SysUserEntity queryByCloudUid(String cloudUid) {
        return toEntity(sysUserDao.queryByCloudUid(cloudUid));
    }

    @Override
    public List<SysUserEntity> queryList() {
        List<SysUserPO> list = sysUserDao.queryList();
        return list == null ? List.of() : list.stream().map(this::toEntity).collect(Collectors.toList());
    }

    @Override
    public void updatePassword(String userId, String encodedPassword) {
        sysUserDao.updatePassword(userId, encodedPassword);
    }

    @Override
    public void updateCloudBinding(String userId, String cloudUid, LocalDateTime cloudBoundAt) {
        sysUserDao.updateCloudBinding(userId, cloudUid, cloudBoundAt);
    }

    @Override
    public void updateCloudMirror(String userId, String nickname, String encodedPassword) {
        sysUserDao.updateCloudMirror(userId, nickname, encodedPassword);
    }

    @Override
    public int migrateLegacyDefaultData(String userId) {
        int total = 0;
        total += userDataMaintenanceDao.migrateSshConnection(userId);
        total += userDataMaintenanceDao.migrateChatSession(userId);
        total += userDataMaintenanceDao.migrateLongTermMemory(userId);
        total += userDataMaintenanceDao.migrateCoreMemory(userId);
        total += userDataMaintenanceDao.migrateSshSessionLog(userId);
        return total;
    }

    private SysUserEntity toEntity(SysUserPO po) {
        if (po == null) {
            return null;
        }
        return SysUserEntity.builder()
                .id(po.getId())
                .userId(po.getUserId())
                .username(po.getUsername())
                .password(po.getPassword())
                .nickname(po.getNickname())
                .role(po.getRole())
                .status(po.getStatus())
                .cloudUid(po.getCloudUid())
                .cloudBoundAt(po.getCloudBoundAt())
                .createdAt(po.getCreatedAt())
                .updatedAt(po.getUpdatedAt())
                .build();
    }

}
