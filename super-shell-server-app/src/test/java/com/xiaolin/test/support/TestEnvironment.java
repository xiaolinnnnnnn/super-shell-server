package com.xiaolin.test.support;

/**
 * 测试环境前置条件。
 *
 * <p>数据库已切换为本地嵌入式 H2（自动化测试使用内存 H2，见
 * {@code src/test/resources/application-test.yml}），不再依赖外部 MySQL 与数据库凭据，
 * 因此数据库相关的 Spring 集成测试默认即可运行。
 *
 * <p>保留 {@link #assumeDatabase()} 作为测试里的统一入口，后续若某类测试需要额外环境条件，
 * 可在此集中判断（无环境时用 JUnit {@code Assume} 跳过而不是报红）。
 *
 * @author xiaolin
 */
public final class TestEnvironment {

    private TestEnvironment() {
    }

    /** 本地嵌入式 H2 无需外部凭据，始终可用 */
    public static boolean databaseConfigured() {
        return true;
    }

    /**
     * 数据库环境前置检查（当前使用内存 H2，始终满足）。
     *
     * <p>用法：{@code @Before public void requireDatabase() { TestEnvironment.assumeDatabase(); }}
     */
    public static void assumeDatabase() {
        // 本地嵌入式 H2 无外部依赖：保留空实现，便于各测试类统一调用
    }
}
