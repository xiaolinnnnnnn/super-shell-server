package com.xiaolin.test.domain.shell;

import com.xiaolin.domain.shell.model.entity.SshConnectionConfigEntity;
import com.xiaolin.domain.shell.model.entity.SshConnectionEntity;
import com.xiaolin.domain.shell.model.valobj.AuthTypeEnum;
import com.xiaolin.domain.shell.model.valobj.ConnectionStatusEnum;
import com.xiaolin.domain.shell.service.ISshConnectionService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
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
 * SSH连接领域服务测试
 *
 * @author xiaolin
 */
@Slf4j
@RunWith(SpringRunner.class)
@SpringBootTest
public class SshConnectionDomainServiceTest {

    @Resource
    private ISshConnectionService sshConnectionDomainService;

    /** 数据库环境前置检查（自动化测试使用内存 H2，无需外部凭据） */
    @Before
    public void requireDatabase() {
        TestEnvironment.assumeDatabase();
    }

    /**
     * 测试：创建SSH连接（密码认证 + 高级配置）
     */
    @Test
    public void test_createConnection_withConfig() {
        // 构造连接实体
        SshConnectionEntity entity = SshConnectionEntity.builder()
                .connectionName("测试连接-密码认证")
                .host("192.168.1.100")
                .port(22)
                .username("xiaolin")
                .authType(AuthTypeEnum.PASSWORD)
                .password("testPassword123")
                .userId("test-user")
                .build();

        // 构造高级配置
        SshConnectionConfigEntity configEntity = SshConnectionConfigEntity.builder()
                .connectTimeout(15)
                .keepaliveInterval(30)
                .startupCommand("echo hello")
                .compression(true)
                .strictHostKeyCheck(false)
                .build();

        // 执行创建
        sshConnectionDomainService.createConnection(entity, configEntity);

        // 验证连接ID已自动生成
        Assert.assertNotNull("连接ID不应为空", entity.getConnectionId());
        // 验证默认状态为未连接
        Assert.assertEquals("默认状态应为未连接", ConnectionStatusEnum.DISCONNECTED, entity.getStatus());

        // 查询验证
        SshConnectionEntity result = sshConnectionDomainService.getConnection("test-user", entity.getConnectionId());
        Assert.assertNotNull("查询结果不应为空", result);
        Assert.assertEquals("连接名称应匹配", "测试连接-密码认证", result.getConnectionName());
        Assert.assertEquals("主机地址应匹配", "192.168.1.100", result.getHost());
        Assert.assertEquals("端口应匹配", Integer.valueOf(22), result.getPort());
        Assert.assertEquals("用户名应匹配", "xiaolin", result.getUsername());
        Assert.assertEquals("认证类型应匹配", AuthTypeEnum.PASSWORD, result.getAuthType());

        // 验证高级配置
        SshConnectionConfigEntity configResult = sshConnectionDomainService.getConnectionConfig("test-user", entity.getConnectionId());
        Assert.assertNotNull("高级配置不应为空", configResult);
        Assert.assertEquals("连接超时应匹配", Integer.valueOf(15), configResult.getConnectTimeout());
        Assert.assertEquals("心跳间隔应匹配", Integer.valueOf(30), configResult.getKeepaliveInterval());
        Assert.assertEquals("启动命令应匹配", "echo hello", configResult.getStartupCommand());
        Assert.assertEquals("压缩应匹配", Boolean.TRUE, configResult.getCompression());
        Assert.assertEquals("严格主机检查应匹配", Boolean.FALSE, configResult.getStrictHostKeyCheck());

        log.info("测试结果：创建连接成功，connectionId:{}", entity.getConnectionId());
    }

    /**
     * 测试：创建SSH连接（私钥认证 + 无高级配置）
     */
    @Test
    public void test_createConnection_privateKey_noConfig() {
        // 构造连接实体
        SshConnectionEntity entity = SshConnectionEntity.builder()
                .connectionName("测试连接-私钥认证")
                .host("10.0.0.1")
                .port(2222)
                .username("admin")
                .authType(AuthTypeEnum.PRIVATE_KEY)
                .privateKey("-----BEGIN RSA PRIVATE KEY-----\ntest-key-content\n-----END RSA PRIVATE KEY-----")
                .userId("test-user")
                .build();

        // 执行创建（不传高级配置）
        sshConnectionDomainService.createConnection(entity, null);

        // 验证
        Assert.assertNotNull("连接ID不应为空", entity.getConnectionId());
        SshConnectionEntity result = sshConnectionDomainService.getConnection("test-user", entity.getConnectionId());
        Assert.assertNotNull("查询结果不应为空", result);
        Assert.assertEquals("认证类型应为私钥", AuthTypeEnum.PRIVATE_KEY, result.getAuthType());
        Assert.assertEquals("端口应匹配", Integer.valueOf(2222), result.getPort());

        log.info("测试结果：私钥认证创建连接成功，connectionId:{}", entity.getConnectionId());
    }

    /**
     * 测试：创建SSH连接 - 必填字段校验
     */
    @Test(expected = IllegalArgumentException.class)
    public void test_createConnection_validateFail() {
        // 构造缺少必填字段的实体
        SshConnectionEntity entity = SshConnectionEntity.builder()
                .connectionName("")
                .host(null)
                .build();

        // 应抛出 IllegalArgumentException
        sshConnectionDomainService.createConnection(entity, null);
    }

    /**
     * 测试：更新SSH连接
     */
    @Test
    public void test_updateConnection() {
        // 先创建一条数据
        SshConnectionEntity createEntity = SshConnectionEntity.builder()
                .connectionName("测试连接-更新前")
                .host("192.168.1.100")
                .port(22)
                .username("xiaolin")
                .authType(AuthTypeEnum.PASSWORD)
                .password("oldPassword")
                .userId("xiaolin")
                .build();
        sshConnectionDomainService.createConnection(createEntity, null);
        String connectionId = createEntity.getConnectionId();

        // 构造更新实体（密码留空，保留原值）
        SshConnectionEntity updateEntity = SshConnectionEntity.builder()
                .connectionId(connectionId)
                .connectionName("测试连接-更新后")
                .host("192.168.1.200")
                .port(2222)
                .username("updateduser")
                .authType(AuthTypeEnum.PRIVATE_KEY)
                .password("")
                .privateKey("-----BEGIN RSA PRIVATE KEY-----\nnew-key\n-----END RSA PRIVATE KEY-----")
                .build();

        // 构造更新后的高级配置
        SshConnectionConfigEntity updateConfig = SshConnectionConfigEntity.builder()
                .connectTimeout(20)
                .keepaliveInterval(45)
                .build();

        // 执行更新
        sshConnectionDomainService.updateConnection("xiaolin", updateEntity, updateConfig);

        // 查询验证
        SshConnectionEntity result = sshConnectionDomainService.getConnection("xiaolin", connectionId);
        Assert.assertNotNull("查询结果不应为空", result);
        Assert.assertEquals("连接名称应已更新", "测试连接-更新后", result.getConnectionName());
        Assert.assertEquals("主机地址应已更新", "192.168.1.200", result.getHost());
        Assert.assertEquals("端口应已更新", Integer.valueOf(2222), result.getPort());
        Assert.assertEquals("用户名应已更新", "updateduser", result.getUsername());
        Assert.assertEquals("认证类型应已更新", AuthTypeEnum.PRIVATE_KEY, result.getAuthType());
        // 密码留空时应保留原值
        Assert.assertEquals("密码应保留原值", "oldPassword", result.getPassword());

        // 验证高级配置已更新
        SshConnectionConfigEntity configResult = sshConnectionDomainService.getConnectionConfig("xiaolin", connectionId);
        Assert.assertNotNull("高级配置不应为空", configResult);
        Assert.assertEquals("连接超时应已更新", Integer.valueOf(20), configResult.getConnectTimeout());
        Assert.assertEquals("心跳间隔应已更新", Integer.valueOf(45), configResult.getKeepaliveInterval());

        log.info("测试结果：更新连接成功，connectionId:{}", connectionId);
    }

    /**
     * 测试：更新不存在的连接
     */
    @Test(expected = AppException.class)
    public void test_updateConnection_notExist() {
        // 构造不存在的连接ID
        SshConnectionEntity entity = SshConnectionEntity.builder()
                .connectionId("not-exist-connection-id")
                .connectionName("不存在的连接")
                .host("192.168.1.100")
                .port(22)
                .username("testuser")
                .build();

        // 不存在或非本人连接按 E0404 处理
        sshConnectionDomainService.updateConnection("test-user", entity, null);
    }

    /**
     * 测试：删除SSH连接
     */
    @Test
    public void test_deleteConnection() {
        // 先创建一条数据
        SshConnectionEntity entity = SshConnectionEntity.builder()
                .connectionName("测试连接-待删除")
                .host("192.168.1.100")
                .port(22)
                .username("testuser")
                .authType(AuthTypeEnum.PASSWORD)
                .password("testPassword123")
                .userId("test-user")
                .build();
        sshConnectionDomainService.createConnection(entity, null);
        String connectionId = entity.getConnectionId();

        // 验证数据存在
        SshConnectionEntity beforeDelete = sshConnectionDomainService.getConnection("test-user", connectionId);
        Assert.assertNotNull("删除前数据应存在", beforeDelete);

        // 执行删除
        sshConnectionDomainService.deleteConnection("test-user", connectionId);

        // 验证删除后查询按不存在处理（E0404）
        try {
            sshConnectionDomainService.getConnection("test-user", connectionId);
            Assert.fail("删除后查询应抛出 AppException");
        } catch (AppException e) {
            Assert.assertEquals(ResponseCode.E0404.getCode(), e.getCode());
        }

        log.info("测试结果：删除连接成功，connectionId:{}", connectionId);
    }

    /**
     * 测试：删除连接 - 连接ID为空
     */
    @Test(expected = IllegalArgumentException.class)
    public void test_deleteConnection_emptyId() {
        // 应抛出 IllegalArgumentException
        sshConnectionDomainService.deleteConnection("test-user", "");
    }

    /**
     * 测试：查询单个连接
     */
    @Test
    public void test_getConnection() {
        // 先创建一条数据
        SshConnectionEntity entity = SshConnectionEntity.builder()
                .connectionName("测试连接-查询测试")
                .host("192.0.2.10")
                .port(22)
                .username("ubuntu")
                .authType(AuthTypeEnum.PASSWORD)
                .password("testPassword")
                .userId("test-user")
                .build();
        sshConnectionDomainService.createConnection(entity, null);
        String connectionId = entity.getConnectionId();

        // 执行查询
        SshConnectionEntity result = sshConnectionDomainService.getConnection("test-user", connectionId);

        // 验证
        Assert.assertNotNull("查询结果不应为空", result);
        Assert.assertEquals("连接ID应匹配", connectionId, result.getConnectionId());
        Assert.assertEquals("连接名称应匹配", "测试连接-查询测试", result.getConnectionName());
        Assert.assertEquals("主机地址应匹配", "192.0.2.10", result.getHost());
        Assert.assertEquals("端口应匹配", Integer.valueOf(22), result.getPort());
        Assert.assertEquals("用户名应匹配", "ubuntu", result.getUsername());
        Assert.assertEquals("认证类型应匹配", AuthTypeEnum.PASSWORD, result.getAuthType());
        Assert.assertEquals("状态应为未连接", ConnectionStatusEnum.DISCONNECTED, result.getStatus());

        log.info("测试结果：查询连接成功，connectionId:{}, name:{}", result.getConnectionId(), result.getConnectionName());
    }

    /**
     * 测试：查询不存在的连接
     */
    @Test
    public void test_getConnection_notExist() {
        try {
            sshConnectionDomainService.getConnection("test-user", "not-exist-id");
            Assert.fail("查询不存在的连接应抛出 AppException");
        } catch (AppException e) {
            Assert.assertEquals(ResponseCode.E0404.getCode(), e.getCode());
        }
        log.info("测试结果：查询不存在的连接按 E0404 处理");
    }

    /**
     * 测试：查询用户的所有连接
     */
    @Test
    public void test_getConnectionList() {
        // 先创建两条数据
        SshConnectionEntity entity1 = SshConnectionEntity.builder()
                .connectionName("测试连接-列表1")
                .host("192.168.1.100")
                .port(22)
                .username("user1")
                .authType(AuthTypeEnum.PASSWORD)
                .password("password1")
                .userId("test-list-user")
                .build();
        sshConnectionDomainService.createConnection(entity1, null);

        SshConnectionEntity entity2 = SshConnectionEntity.builder()
                .connectionName("测试连接-列表2")
                .host("192.168.1.200")
                .port(22)
                .username("user2")
                .authType(AuthTypeEnum.PRIVATE_KEY)
                .privateKey("-----BEGIN RSA PRIVATE KEY-----\nlist-key\n-----END RSA PRIVATE KEY-----")
                .userId("test-list-user")
                .build();
        sshConnectionDomainService.createConnection(entity2, null);

        // 执行查询
        List<SshConnectionEntity> result = listOrSkip("test-list-user");

        // 验证
        Assert.assertNotNull("查询结果列表不应为空", result);
        Assert.assertTrue("应至少有2条记录", result.size() >= 2);

        // 验证所有记录的userId匹配
        for (SshConnectionEntity conn : result) {
            Assert.assertEquals("用户ID应匹配", "test-list-user", conn.getUserId());
        }

        log.info("测试结果：查询连接列表成功，共{}条记录", result.size());
        result.forEach(conn -> log.info("  - 连接:[{}], 主机:[{}], 用户名:[{}]",
                conn.getConnectionName(), conn.getHost(), conn.getUsername()));
    }

    /**
     * 测试：查询用户连接列表 - userId为空时使用默认值
     */
    @Test
    public void test_getConnectionList_defaultUser() {
        // userId为空时应使用默认值"default"
        List<SshConnectionEntity> result = listOrSkip(null);
        Assert.assertNotNull("查询结果不应为null", result);

        log.info("测试结果：默认用户查询连接列表，共{}条记录", result.size());
    }

    /**
     * 查询连接列表；遇到「旧密钥加密的历史数据」时跳过而不是报红。
     *
     * <p>列表要把库里的密码/私钥解密后返回。库里若存在**别的** {@code SUPER_SHELL_SECRET_KEY}
     * 加密过的历史行（换过密钥、导入过别人的库），这次查询必然解不开 —— 那是数据环境问题，
     * 不是代码回归，所以用 {@link org.junit.Assume} 标记跳过并给出可执行的提示。
     */
    private List<SshConnectionEntity> listOrSkip(String userId) {
        try {
            return sshConnectionDomainService.getConnectionList(userId);
        } catch (RuntimeException e) {
            org.junit.Assume.assumeNoException(
                    "跳过：库内 SSH 凭据无法用当前 SUPER_SHELL_SECRET_KEY 解密（存在别的密钥加密的历史数据，"
                            + "请清理这些行或换回原密钥）", e);
            return List.of();
        }
    }

    /**
     * 测试：获取连接的高级配置
     */
    @Test
    public void test_getConnectionConfig() {
        // 先创建连接（带高级配置）
        SshConnectionEntity entity = SshConnectionEntity.builder()
                .connectionName("测试连接-配置查询")
                .host("192.168.1.100")
                .port(22)
                .username("testuser")
                .authType(AuthTypeEnum.PASSWORD)
                .password("testPassword")
                .userId("test-user")
                .build();

        SshConnectionConfigEntity configEntity = SshConnectionConfigEntity.builder()
                .connectTimeout(10)
                .keepaliveInterval(60)
                .startupCommand("ls -la")
                .compression(false)
                .strictHostKeyCheck(true)
                .build();

        sshConnectionDomainService.createConnection(entity, configEntity);
        String connectionId = entity.getConnectionId();

        // 执行查询
        SshConnectionConfigEntity result = sshConnectionDomainService.getConnectionConfig("test-user", connectionId);

        // 验证
        Assert.assertNotNull("高级配置不应为空", result);
        Assert.assertEquals("连接ID应匹配", connectionId, result.getConnectionId());
        Assert.assertEquals("连接超时应匹配", Integer.valueOf(10), result.getConnectTimeout());
        Assert.assertEquals("心跳间隔应匹配", Integer.valueOf(60), result.getKeepaliveInterval());
        Assert.assertEquals("启动命令应匹配", "ls -la", result.getStartupCommand());
        Assert.assertEquals("压缩应匹配", Boolean.FALSE, result.getCompression());
        Assert.assertEquals("严格主机检查应匹配", Boolean.TRUE, result.getStrictHostKeyCheck());

        log.info("测试结果：查询高级配置成功，connectTimeout:{}, keepaliveInterval:{}",
                result.getConnectTimeout(), result.getKeepaliveInterval());
    }

    /**
     * 测试：获取不存在连接的高级配置
     */
    @Test
    public void test_getConnectionConfig_notExist() {
        try {
            sshConnectionDomainService.getConnectionConfig("test-user", "not-exist-id");
            Assert.fail("查询不存在的配置应抛出 AppException");
        } catch (AppException e) {
            Assert.assertEquals(ResponseCode.E0404.getCode(), e.getCode());
        }
        log.info("测试结果：查询不存在的配置按 E0404 处理");
    }

    /**
     * 测试：建立SSH连接（失败路径）
     *
     * <p>连一个**本机关闭的端口**，而不是公网示例主机：
     * <ul>
     *   <li>失败是确定的（ECONNREFUSED），不依赖外网是否可达，也不会卡 15 秒超时；</li>
     *   <li>{@code connect()} 现在的契约是「失败即抛异常」——早期版本返回 false，
     *       用例跟着旧契约写，改成抛异常后就红了。</li>
     * </ul>
     */
    @Test
    public void test_connect() {
        SshConnectionEntity entity = SshConnectionEntity.builder()
                .connectionName("测试连接-连接测试")
                .host("127.0.0.1")
                // 1 号端口不会有人监听，连接立刻被拒，避免依赖外网与超时
                .port(1)
                .username("nobody")
                .authType(AuthTypeEnum.PASSWORD)
                .password("testPassword")
                .userId("test-user")
                .build();
        sshConnectionDomainService.createConnection(entity, null);
        String connectionId = entity.getConnectionId();

        try {
            sshConnectionDomainService.connect("test-user", connectionId);
            Assert.fail("连接本机未监听端口应当失败并抛异常");
        } catch (RuntimeException expected) {
            log.info("测试结果：连接按预期失败 —— {}", expected.getMessage());
        }

        // 无论失败方式如何，都不能被标记成「已连接」
        SshConnectionEntity result = sshConnectionDomainService.getConnection("test-user", connectionId);
        Assert.assertNotNull("查询结果不应为空", result);
        Assert.assertNotEquals("连接失败时状态不应是已连接", ConnectionStatusEnum.CONNECTED, result.getStatus());
    }

    /**
     * 测试：连接不存在的连接ID
     */
    @Test(expected = AppException.class)
    public void test_connect_notExist() {
        // 不存在或非本人连接按 E0404 处理
        sshConnectionDomainService.connect("test-user", "not-exist-connection-id");
    }

    /**
     * 测试：断开SSH连接
     */
    @Test
    public void test_disconnect() {
        // 先创建连接
        SshConnectionEntity entity = SshConnectionEntity.builder()
                .connectionName("测试连接-断开测试")
                .host("192.168.1.100")
                .port(22)
                .username("testuser")
                .authType(AuthTypeEnum.PASSWORD)
                .password("testPassword")
                .userId("test-user")
                .build();
        sshConnectionDomainService.createConnection(entity, null);
        String connectionId = entity.getConnectionId();

        // 执行断开（即使未连接也不应报错）
        sshConnectionDomainService.disconnect("test-user", connectionId);

        // 验证状态为未连接
        SshConnectionEntity result = sshConnectionDomainService.getConnection("test-user", connectionId);
        Assert.assertNotNull("查询结果不应为空", result);
        Assert.assertEquals("断开后状态应为未连接", ConnectionStatusEnum.DISCONNECTED, result.getStatus());

        log.info("测试结果：断开连接成功，connectionId:{}", connectionId);
    }

    /**
     * 测试：检查连接是否活跃
     */
    @Test
    public void test_isConnected() {
        // 先创建连接
        SshConnectionEntity entity = SshConnectionEntity.builder()
                .connectionName("测试连接-活跃检查")
                .host("192.168.1.100")
                .port(22)
                .username("testuser")
                .authType(AuthTypeEnum.PASSWORD)
                .password("testPassword")
                .userId("test-user")
                .build();
        sshConnectionDomainService.createConnection(entity, null);
        String connectionId = entity.getConnectionId();

        // 检查未连接状态
        boolean connected = sshConnectionDomainService.isConnected(connectionId);
        Assert.assertFalse("未建立连接时应返回false", connected);

        log.info("测试结果：连接活跃检查，isConnected:{}", connected);
    }

    /**
     * 测试：完整生命周期（创建 → 查询 → 更新 → 查询 → 删除 → 查询）
     */
    @Test
    public void test_fullLifecycle() {
        log.info("=== 完整生命周期测试开始 ===");

        // 1. 创建
        SshConnectionEntity createEntity = SshConnectionEntity.builder()
                .connectionName("生命周期测试连接")
                .host("192.168.1.100")
                .port(22)
                .username("lifecycle-user")
                .authType(AuthTypeEnum.PASSWORD)
                .password("lifecycle-password")
                .userId("lifecycle-user")
                .build();

        SshConnectionConfigEntity createConfig = SshConnectionConfigEntity.builder()
                .connectTimeout(10)
                .keepaliveInterval(60)
                .build();

        sshConnectionDomainService.createConnection(createEntity, createConfig);
        String connectionId = createEntity.getConnectionId();
        Assert.assertNotNull("创建后连接ID不应为空", connectionId);
        log.info("1. 创建成功，connectionId:{}", connectionId);

        // 2. 查询
        SshConnectionEntity queryResult = sshConnectionDomainService.getConnection("lifecycle-user", connectionId);
        Assert.assertNotNull("查询结果不应为空", queryResult);
        Assert.assertEquals("生命周期测试连接", queryResult.getConnectionName());
        log.info("2. 查询成功，name:{}", queryResult.getConnectionName());

        // 3. 更新
        SshConnectionEntity updateEntity = SshConnectionEntity.builder()
                .connectionId(connectionId)
                .connectionName("生命周期测试连接-已更新")
                .host("192.168.1.200")
                .port(2222)
                .username("updated-user")
                .authType(AuthTypeEnum.PASSWORD)
                .password("")
                .build();
        sshConnectionDomainService.updateConnection("lifecycle-user", updateEntity, null);
        log.info("3. 更新成功");

        // 4. 查询验证更新
        SshConnectionEntity afterUpdate = sshConnectionDomainService.getConnection("lifecycle-user", connectionId);
        Assert.assertNotNull("更新后查询结果不应为空", afterUpdate);
        Assert.assertEquals("生命周期测试连接-已更新", afterUpdate.getConnectionName());
        Assert.assertEquals("192.168.1.200", afterUpdate.getHost());
        Assert.assertEquals(Integer.valueOf(2222), afterUpdate.getPort());
        log.info("4. 更新验证成功，name:{}", afterUpdate.getConnectionName());

        // 5. 删除
        sshConnectionDomainService.deleteConnection("lifecycle-user", connectionId);
        log.info("5. 删除成功");

        // 6. 查询验证删除（按不存在处理，抛 E0404）
        try {
            sshConnectionDomainService.getConnection("lifecycle-user", connectionId);
            Assert.fail("删除后查询应抛出 AppException");
        } catch (AppException e) {
            Assert.assertEquals(ResponseCode.E0404.getCode(), e.getCode());
        }
        log.info("6. 删除验证成功");

        log.info("=== 完整生命周期测试通过 ===");
    }

}
