package com.xiaolin.test.infrastructure.dao;

import com.xiaolin.infrastructure.dao.ISshConnectionDao;
import com.xiaolin.infrastructure.dao.po.SshConnectionPO;
import com.xiaolin.test.support.TestEnvironment;
import lombok.extern.slf4j.Slf4j;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit4.SpringRunner;

import jakarta.annotation.Resource;
import java.util.List;

/**
 * SSH连接配置DAO测试
 *
 * @author xiaolin
 */
@Slf4j
@RunWith(SpringRunner.class)
@SpringBootTest
public class SshConnectionDAOTest {

    @Resource
    private ISshConnectionDao sshConnectionDAO;

    /** 数据库环境前置检查（自动化测试使用内存 H2，无需外部凭据） */
    @Before
    public void requireDatabase() {
        TestEnvironment.assumeDatabase();
    }

    /**
     * 测试：插入SSH连接配置
     *
     * <p><b>必须自己清掉插入的行。</b>这里写的是 {@code encrypted=1} + 明文密码——
     * 这是"假装已加密"的脏数据：一旦留在库里，应用侧
     * {@code queryConnectionListByUserId} 解密时会直接抛
     * {@code NegativeArraySizeException}，整个连接列表接口 500。
     * （排查线上"连接列表打不开"时先查这张表有没有 {@code test-*} 残留。）
     */
    @Test
    public void test_insert() {
        String testConnectionId = "test-insert-" + System.currentTimeMillis();
        SshConnectionPO po = SshConnectionPO.builder()
                .connectionId(testConnectionId)
                .connectionName("测试连接-插入")
                .host("192.168.1.100")
                .port(22)
                .username("testuser")
                .authType(1)
                .password("testPassword123")
                .privateKey(null)
                .encrypted(1)
                .status(0)
                .userId("default")
                .build();

        try {
            sshConnectionDAO.insert(po);
            Assert.assertNotNull("主键不应为空", po.getId());
            log.info("测试结果：插入成功，主键ID:{}", po.getId());
        } finally {
            sshConnectionDAO.delete(testConnectionId);
        }
    }

    /**
     * 测试：更新SSH连接配置
     */
    @Test
    public void test_update() {
        // 先插入一条数据
        String testConnectionId = "test-update-" + System.currentTimeMillis();
        SshConnectionPO insertPo = SshConnectionPO.builder()
                .connectionId(testConnectionId)
                .connectionName("测试连接-原始名称")
                .host("192.168.1.100")
                .port(22)
                .username("testuser")
                .authType(1)
                .password("testPassword123")
                .privateKey(null)
                .encrypted(1)
                .status(0)
                .userId("default")
                .build();
        sshConnectionDAO.insert(insertPo);

        try {
            // 执行更新
            SshConnectionPO updatePo = SshConnectionPO.builder()
                    .connectionId(testConnectionId)
                    .connectionName("测试连接-更新后名称")
                    .host("192.168.1.200")
                    .port(2222)
                    .username("updateduser")
                    .authType(2)
                    .password(null)
                    .privateKey("-----BEGIN RSA PRIVATE KEY-----")
                    .encrypted(1)
                    .status(1)
                    .userId("default")
                    .build();
            sshConnectionDAO.update(updatePo);

            // 查询验证
            SshConnectionPO queryResult = sshConnectionDAO.queryByConnectionId(testConnectionId);
            Assert.assertNotNull("查询结果不应为空", queryResult);
            Assert.assertEquals("连接名称应已更新", "测试连接-更新后名称", queryResult.getConnectionName());
            Assert.assertEquals("主机地址应已更新", "192.168.1.200", queryResult.getHost());
            Assert.assertEquals("端口应已更新", Integer.valueOf(2222), queryResult.getPort());
            Assert.assertEquals("用户名应已更新", "updateduser", queryResult.getUsername());
            Assert.assertEquals("认证类型应已更新", Integer.valueOf(2), queryResult.getAuthType());
            Assert.assertEquals("状态应已更新", Integer.valueOf(1), queryResult.getStatus());

            log.info("测试结果：更新成功");
        } finally {
            /* 同上：假凭据留在库里会让连接列表接口解密失败 */
            sshConnectionDAO.delete(testConnectionId);
        }
    }

    /**
     * 测试：根据连接ID查询配置
     *
     * <p>自己插入、自己查、自己清：不依赖库里是否恰好存在某个固定 ID 的种子数据
     * （原来写死 {@code 0eb185a6...} 并在任何环境都断言"腾讯云服务器-测试机"，
     * 换台机器必然失败）。
     */
    @Test
    public void test_queryByConnectionId() {
        String testConnectionId = "test-query-" + System.currentTimeMillis();
        SshConnectionPO insertPo = SshConnectionPO.builder()
                .connectionId(testConnectionId)
                .connectionName("测试连接-查询")
                .host("192.168.1.101")
                .port(22)
                .username("queryuser")
                .authType(1)
                .password("testPassword123")
                .privateKey(null)
                .encrypted(1)
                .status(0)
                .userId("default")
                .build();
        sshConnectionDAO.insert(insertPo);

        try {
            SshConnectionPO result = sshConnectionDAO.queryByConnectionId(testConnectionId);
            Assert.assertNotNull("查询结果不应为空", result);
            Assert.assertEquals("连接ID应匹配", testConnectionId, result.getConnectionId());
            Assert.assertEquals("连接名称应匹配", "测试连接-查询", result.getConnectionName());
            Assert.assertEquals("主机地址应匹配", "192.168.1.101", result.getHost());
            Assert.assertEquals("端口应匹配", Integer.valueOf(22), result.getPort());
            Assert.assertEquals("用户名应匹配", "queryuser", result.getUsername());

            log.info("测试结果：查询成功，连接名称:{}, 主机:{}", result.getConnectionName(), result.getHost());
        } finally {
            sshConnectionDAO.delete(testConnectionId);
        }
    }

    /**
     * 测试：根据连接ID删除配置（逻辑删除）
     */
    @Test
    public void test_delete() {
        // 先插入一条数据
        String testConnectionId = "test-delete-" + System.currentTimeMillis();
        SshConnectionPO insertPo = SshConnectionPO.builder()
                .connectionId(testConnectionId)
                .connectionName("测试连接-删除测试")
                .host("192.168.1.100")
                .port(22)
                .username("testuser")
                .authType(1)
                .password("testPassword123")
                .privateKey(null)
                .encrypted(1)
                .status(0)
                .userId("default")
                .build();
        sshConnectionDAO.insert(insertPo);

        // 验证数据存在
        SshConnectionPO beforeDelete = sshConnectionDAO.queryByConnectionId(testConnectionId);
        Assert.assertNotNull("删除前数据应存在", beforeDelete);
        Assert.assertEquals("删除前deleted应为0", Integer.valueOf(0), beforeDelete.getDeleted());

        // 执行删除（逻辑删除）
        sshConnectionDAO.delete(testConnectionId);

        // 验证逻辑删除生效（查询会自动过滤deleted=1的数据）
        SshConnectionPO afterDelete = sshConnectionDAO.queryByConnectionId(testConnectionId);
        Assert.assertNull("逻辑删除后查询结果应为空", afterDelete);

        log.info("测试结果：逻辑删除成功");
    }

    /**
     * 测试：根据用户ID查询配置列表
     */
    @Test
    public void test_queryListByUserId() {
        String testConnectionId = "test-list-" + System.currentTimeMillis();
        String testUserId = "test-list-user";
        SshConnectionPO po = SshConnectionPO.builder()
                .connectionId(testConnectionId)
                .connectionName("测试连接-列表查询")
                .host("192.168.1.100")
                .port(22)
                .username("testuser")
                .authType(1)
                .password("testPassword123")
                .privateKey(null)
                .encrypted(1)
                .status(0)
                .userId(testUserId)
                .build();
        try {
            sshConnectionDAO.insert(po);
            List<SshConnectionPO> result = sshConnectionDAO.queryListByUserId(testUserId);

            Assert.assertNotNull("查询结果列表不应为空", result);
            Assert.assertTrue("应至少有一条记录", result.size() > 0);
            Assert.assertTrue("应包含刚插入的记录",
                    result.stream().anyMatch(item -> testConnectionId.equals(item.getConnectionId())));
            for (SshConnectionPO item : result) {
                Assert.assertEquals("用户ID应匹配", testUserId, item.getUserId());
            }
            log.info("测试结果：查询成功，共{}条记录", result.size());
        } finally {
            sshConnectionDAO.delete(testConnectionId);
        }
    }

}
