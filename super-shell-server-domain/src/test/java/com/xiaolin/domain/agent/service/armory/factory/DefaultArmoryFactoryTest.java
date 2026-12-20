package com.xiaolin.domain.agent.service.armory.factory;

import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import org.junit.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.context.ApplicationContext;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DefaultArmoryFactory 单元测试
 *
 * <p>锁定智能体查找失败的对外契约：未装配的 agentId 统一翻译成 E0001 业务异常，
 * 而不是把 Spring 容器的 NoSuchBeanDefinitionException 直接抛给前端。
 *
 * @author xiaolin
 */
public class DefaultArmoryFactoryTest {

    /** 一个未在容器中装配的示例 ID */
    private static final String UNKNOWN_AGENT_ID = "not-assembled-id";

    @Test
    public void shouldThrowE0001WhenAgentNotAssembled() throws Exception {
        DefaultArmoryFactory factory = new DefaultArmoryFactory();
        ApplicationContext applicationContext = mock(ApplicationContext.class);
        when(applicationContext.getBean(UNKNOWN_AGENT_ID, AiAgentRegisterVO.class))
                .thenThrow(new NoSuchBeanDefinitionException(UNKNOWN_AGENT_ID));
        setField(factory, "applicationContext", applicationContext);

        try {
            factory.getAiAgentRegisterVO(UNKNOWN_AGENT_ID);
            fail("未装配的 agentId 应抛 AppException");
        } catch (AppException e) {
            assertEquals(ResponseCode.E0001.getCode(), e.getCode());
            assertEquals(ResponseCode.E0001.getInfo(), e.getInfo());
            assertFalse("错误信息不应暴露内部 agentId", e.getInfo().contains(UNKNOWN_AGENT_ID));
        }
    }

    @Test
    public void shouldReturnRegisterVoWhenAgentAssembled() throws Exception {
        DefaultArmoryFactory factory = new DefaultArmoryFactory();
        AiAgentRegisterVO registerVO = new AiAgentRegisterVO();
        ApplicationContext applicationContext = mock(ApplicationContext.class);
        when(applicationContext.getBean("100000", AiAgentRegisterVO.class)).thenReturn(registerVO);
        setField(factory, "applicationContext", applicationContext);

        assertEquals(registerVO, factory.getAiAgentRegisterVO("100000"));
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

}
