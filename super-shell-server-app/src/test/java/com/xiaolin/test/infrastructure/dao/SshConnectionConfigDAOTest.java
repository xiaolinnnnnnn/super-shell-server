package com.xiaolin.test.infrastructure.dao;

import com.xiaolin.infrastructure.dao.ISshConnectionConfigDao;
import com.xiaolin.infrastructure.dao.po.SshConnectionConfigPO;
import com.xiaolin.test.support.TestEnvironment;
import lombok.extern.slf4j.Slf4j;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit4.SpringRunner;

import jakarta.annotation.Resource;

/**
 * SSH连接高级配置DAO测试
 *
 * @author xiaolin
 */
@Slf4j
@RunWith(SpringRunner.class)
@SpringBootTest
public class SshConnectionConfigDAOTest {

    @Resource
    private ISshConnectionConfigDao sshConnectionConfigDAO;

    /** 数据库环境前置检查（自动化测试使用内存 H2，无需外部凭据） */
    @Before
    public void requireDatabase() {
        TestEnvironment.assumeDatabase();
    }

    /**
     * 测试：插入或更新SSH连接高级配置
     *
     * <p>原来写死别人的 {@code 0eb185a6...}，等于篡改一条真实配置；换成独立 ID，
     * 不碰任何已有数据。
     */
    @Test
    public void test_insertOrUpdate() {
        SshConnectionConfigPO po = SshConnectionConfigPO.builder()
                .connectionId("test-config-" + System.currentTimeMillis())
                .connectTimeout(30)
                .keepaliveInterval(60)
                .startupCommand(null)
                .compression(0)
                .strictHostKeyCheck(1)
                .knownHosts(null)
                .build();

        sshConnectionConfigDAO.insertOrUpdate(po);

        log.info("测试结果：插入或更新成功");
    }

    /**
     * 测试：根据连接ID查询高级配置
     *
     * <p>自己插一条再查（配置 DAO 没有 delete，只能靠唯一 ID 互不干扰），
     * 不再依赖库里恰好存在某个固定 ID。
     */
    @Test
    public void test_queryByConnectionId() {
        String testConnectionId = "test-config-query-" + System.currentTimeMillis();
        sshConnectionConfigDAO.insertOrUpdate(SshConnectionConfigPO.builder()
                .connectionId(testConnectionId)
                .connectTimeout(30)
                .keepaliveInterval(60)
                .startupCommand(null)
                .compression(0)
                .strictHostKeyCheck(1)
                .knownHosts(null)
                .build());

        SshConnectionConfigPO result = sshConnectionConfigDAO.queryByConnectionId(testConnectionId);

        Assert.assertNotNull("查询结果不应为空", result);
        Assert.assertEquals("连接ID应匹配", testConnectionId, result.getConnectionId());
        Assert.assertEquals("连接超时时间应匹配", Integer.valueOf(30), result.getConnectTimeout());
        Assert.assertEquals("保活间隔应匹配", Integer.valueOf(60), result.getKeepaliveInterval());

        log.info("测试结果：查询成功，配置信息 - connectTimeout:{}, keepaliveInterval:{}",
                result.getConnectTimeout(), result.getKeepaliveInterval());
    }

    /**
     * 测试：插入新配置后查询验证
     */
    @Test
    public void test_insertOrUpdate_and_query() {
        // 构造新测试数据（使用UUID作为connectionId避免冲突）
        String testConnectionId = "test-" + System.currentTimeMillis();
        SshConnectionConfigPO po = SshConnectionConfigPO.builder()
                .connectionId(testConnectionId)
                .connectTimeout(60)
                .keepaliveInterval(120)
                .startupCommand("echo 'Hello World'")
                .compression(1)
                .strictHostKeyCheck(0)
                .knownHosts("github.com ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl")
                .build();

        // 插入配置
        sshConnectionConfigDAO.insertOrUpdate(po);
        log.info("测试结果：插入新配置成功，connectionId:{}", testConnectionId);

        // 查询验证
        SshConnectionConfigPO queryResult = sshConnectionConfigDAO.queryByConnectionId(testConnectionId);
        Assert.assertNotNull("查询结果不应为空", queryResult);
        Assert.assertEquals("连接ID应匹配", testConnectionId, queryResult.getConnectionId());
        Assert.assertEquals("连接超时时间应匹配", Integer.valueOf(60), queryResult.getConnectTimeout());
        Assert.assertEquals("保活间隔应匹配", Integer.valueOf(120), queryResult.getKeepaliveInterval());
        Assert.assertEquals("启动命令应匹配", "echo 'Hello World'", queryResult.getStartupCommand());
        Assert.assertEquals("压缩标志应匹配", Integer.valueOf(1), queryResult.getCompression());
        Assert.assertEquals("严格主机密钥检查应匹配", Integer.valueOf(0), queryResult.getStrictHostKeyCheck());

        log.info("测试结果：插入并查询验证成功");
    }

}
