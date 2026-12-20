package com.xiaolin.config;

import com.xiaolin.domain.business.service.IUserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Configuration;

/**
 * 用户引导：启动完成后迁移存量 default 数据、补建智能体配置（不再自动创建本地管理员，账号由官网统一管理）
 *
 * @author xiaolin
 */
@Slf4j
@Configuration
public class UserBootstrapConfig implements ApplicationListener<ApplicationReadyEvent> {

    @Resource
    private IUserService userService;

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        userService.bootstrap();
    }

}
