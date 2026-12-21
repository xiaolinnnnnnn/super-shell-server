package com.xiaolin.test.trigger;

import cn.dev33.satoken.stp.StpUtil;
import com.xiaolin.api.dto.SyncVersionResponseDTO;
import com.xiaolin.api.response.Response;
import com.xiaolin.domain.sync.model.valobj.DataVersion;
import com.xiaolin.domain.sync.service.ISyncVersionService;
import com.xiaolin.trigger.http.SyncController;
import com.xiaolin.types.enums.ResponseCode;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SyncController 单元测试
 *
 * <p>健康探针不依赖登录态；数据版本接口按当前登录用户查询并透传分区指纹。
 *
 * @author xiaolin
 */
public class SyncControllerTest {

    private ISyncVersionService syncVersionService;
    private SyncController controller;
    private MockedStatic<StpUtil> stpUtilMock;

    @Before
    public void setUp() throws Exception {
        syncVersionService = mock(ISyncVersionService.class);
        controller = new SyncController();
        setField(controller, "syncVersionService", syncVersionService);
        stpUtilMock = mockStatic(StpUtil.class);
    }

    @After
    public void tearDown() {
        if (stpUtilMock != null) {
            stpUtilMock.close();
        }
    }

    @Test
    public void health_shouldReturnUpWithoutLogin() {
        Response<Map<String, Object>> response = controller.health();

        assertEquals(ResponseCode.SUCCESS.getCode(), response.getCode());
        assertNotNull(response.getData());
        assertEquals("UP", response.getData().get("status"));
        stpUtilMock.verify(StpUtil::getLoginIdAsString, never());
    }

    @Test
    public void version_shouldReturnCurrentUserSections() {
        stpUtilMock.when(StpUtil::getLoginIdAsString).thenReturn("user-001");
        Map<String, String> sections = new LinkedHashMap<>();
        sections.put("models", "hash-models");
        sections.put("agents", "hash-agents");
        when(syncVersionService.queryVersion("user-001"))
                .thenReturn(DataVersion.builder().revision("rev-001").sections(sections).build());

        Response<SyncVersionResponseDTO> response = controller.version();

        assertEquals(ResponseCode.SUCCESS.getCode(), response.getCode());
        assertNotNull(response.getData());
        assertEquals("rev-001", response.getData().getRevision());
        assertEquals("hash-models", response.getData().getSections().get("models"));
        assertEquals("hash-agents", response.getData().getSections().get("agents"));
        verify(syncVersionService).queryVersion("user-001");
    }

    private void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

}
