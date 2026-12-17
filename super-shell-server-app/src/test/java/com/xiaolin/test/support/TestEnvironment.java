package com.xiaolin.test.support;

import org.junit.Assume;

/**
 * 测试环境前置条件。
 *
 * <p>本项目里有一批「真库 / 真机」集成测试：它们本身有价值（验证 MyBatis 映射、领域服务事务等），
 * 但必须连本地 MySQL 才能跑。CI 或别人的机器上没有凭据时，应该<b>跳过</b>而不是报红——
 * 所以用 {@link Assume} 而不是注释掉：有环境就正常跑，没环境就跳过并给出提示。
 *
 * <p>凭据来源与 {@code application-dev.yml} 一致：{@code SUPER_SHELL_DB_PASSWORD}。
 * 既支持环境变量（命令行 {@code export}），也支持 {@code -D} 系统属性（IDEA 里跑）。
 *
 * @author xiaolin
 */
public final class TestEnvironment {

    /** 判断是否需要数据库凭据的属性名 */
    private static final String DB_PASSWORD_KEY = "SUPER_SHELL_DB_PASSWORD";

    private TestEnvironment() {
    }

    /** 本机是否配置了数据库凭据 */
    public static boolean databaseConfigured() {
        return notBlank(System.getenv(DB_PASSWORD_KEY)) || notBlank(System.getProperty(DB_PASSWORD_KEY));
    }

    /**
     * 没有数据库凭据时跳过当前用例（JUnit4 记为 skipped，不算失败）。
     *
     * <p>用法：{@code @Before public void requireDatabase() { TestEnvironment.assumeDatabase(); }}
     */
    public static void assumeDatabase() {
        Assume.assumeTrue(
                "跳过：未配置 MySQL 凭据（export " + DB_PASSWORD_KEY + "=... 或 -D" + DB_PASSWORD_KEY + "=...）",
                databaseConfigured());
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
