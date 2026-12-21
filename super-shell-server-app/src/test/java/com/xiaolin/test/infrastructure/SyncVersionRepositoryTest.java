package com.xiaolin.test.infrastructure;

import com.xiaolin.domain.sync.adapter.repository.ISyncVersionRepository;
import com.xiaolin.domain.sync.model.valobj.DataVersion;
import com.xiaolin.domain.sync.service.ISyncVersionService;
import com.xiaolin.test.support.TestEnvironment;
import jakarta.annotation.Resource;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit4.SpringRunner;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * 用户数据版本（热更新指纹）集成测试
 *
 * <p>验证各数据域查询在 H2 上可执行、数据变更会改变对应分区指纹且互不串扰。
 *
 * @author xiaolin
 */
@RunWith(SpringRunner.class)
@SpringBootTest
public class SyncVersionRepositoryTest {

    @Resource
    private ISyncVersionRepository syncVersionRepository;

    @Resource
    private ISyncVersionService syncVersionService;

    @Resource
    private JdbcTemplate jdbcTemplate;

    @Before
    public void requireDatabase() {
        TestEnvironment.assumeDatabase();
    }

    @Test
    public void querySections_shouldChangeOnlyAffectedSection() {
        String userId = "sync-test-user-" + System.nanoTime();
        Map<String, String> baseline = syncVersionRepository.querySections(userId);
        assertEquals(6, baseline.size());
        for (String section : new String[]{"user", "ssh", "models", "agents", "sessions", "messages"}) {
            assertNotNull("缺少分区指纹: " + section, baseline.get(section));
            assertTrue("分区指纹不应为空: " + section, baseline.get(section).length() > 0);
        }

        /* 模型配置新增 → models 变化，其它分区不变 */
        jdbcTemplate.update(
                "INSERT INTO model_config (user_id, name, base_url, api_key, model_name) VALUES (?, ?, ?, ?, ?)",
                userId, "sync-model", "https://api.example.com/", "cipher", "demo-model");
        Map<String, String> afterModel = syncVersionRepository.querySections(userId);
        assertNotEquals(baseline.get("models"), afterModel.get("models"));
        assertEquals(baseline.get("ssh"), afterModel.get("ssh"));
        assertEquals(baseline.get("sessions"), afterModel.get("sessions"));
        assertEquals(baseline.get("messages"), afterModel.get("messages"));

        /* 智能体绑定变化 → agents 变化 */
        jdbcTemplate.update(
                "INSERT INTO agent_config (user_id, agent_id, name, model_config_id) VALUES (?, ?, ?, ?)",
                userId, "100000", "SSH Agent", 1);
        Map<String, String> afterAgent = syncVersionRepository.querySections(userId);
        assertNotEquals(afterModel.get("agents"), afterAgent.get("agents"));
        assertEquals(afterModel.get("models"), afterAgent.get("models"));

        /* SSH 连接新增 → ssh 变化；仅运行态 status 变化 → ssh 指纹保持不变 */
        String connectionId = "sync-conn-" + System.nanoTime();
        jdbcTemplate.update(
                "INSERT INTO ssh_connection (connection_id, connection_name, host, port, username, auth_type, "
                        + "password, encrypted, status, user_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                connectionId, "sync-server", "127.0.0.1", 22, "root", 1, "cipher", 1, 0, userId);
        Map<String, String> afterSsh = syncVersionRepository.querySections(userId);
        assertNotEquals(afterAgent.get("ssh"), afterSsh.get("ssh"));

        jdbcTemplate.update("UPDATE ssh_connection SET status = 1 WHERE connection_id = ?", connectionId);
        Map<String, String> afterStatus = syncVersionRepository.querySections(userId);
        assertEquals("连接状态变化不应触发配置刷新", afterSsh.get("ssh"), afterStatus.get("ssh"));

        /* 会话与消息新增 → sessions / messages 变化 */
        String sessionId = "sync-session-" + System.nanoTime();
        jdbcTemplate.update(
                "INSERT INTO chat_session (id, agent_id, user_id, title, message_count) VALUES (?, ?, ?, ?, ?)",
                sessionId, "100000", userId, "同步会话", 0);
        Map<String, String> afterSession = syncVersionRepository.querySections(userId);
        assertNotEquals(afterStatus.get("sessions"), afterSession.get("sessions"));
        assertEquals(afterStatus.get("messages"), afterSession.get("messages"));

        jdbcTemplate.update(
                "INSERT INTO chat_message (session_id, role, content) VALUES (?, ?, ?)",
                sessionId, "user", "hello");
        Map<String, String> afterMessage = syncVersionRepository.querySections(userId);
        assertNotEquals(afterSession.get("messages"), afterMessage.get("messages"));

        /* 用户昵称变化 → user 变化 */
        jdbcTemplate.update(
                "INSERT INTO sys_user (user_id, username, password, nickname) VALUES (?, ?, ?, ?)",
                userId, "sync_user_" + System.nanoTime(), "hash", "nick-1");
        Map<String, String> afterUser = syncVersionRepository.querySections(userId);
        jdbcTemplate.update("UPDATE sys_user SET nickname = ? WHERE user_id = ?", "nick-2", userId);
        Map<String, String> afterNickname = syncVersionRepository.querySections(userId);
        assertNotEquals(afterUser.get("user"), afterNickname.get("user"));
    }

    @Test
    public void queryVersion_shouldBeStableWhenDataUnchanged() {
        String userId = "sync-test-stable-" + System.nanoTime();
        DataVersion first = syncVersionService.queryVersion(userId);
        DataVersion second = syncVersionService.queryVersion(userId);

        assertNotNull(first.getRevision());
        assertEquals(first.getRevision(), second.getRevision());
        assertEquals(first.getSections(), second.getSections());
    }

}
