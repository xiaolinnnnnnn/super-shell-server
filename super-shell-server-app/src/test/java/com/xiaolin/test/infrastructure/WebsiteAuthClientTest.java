package com.xiaolin.test.infrastructure;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.xiaolin.infrastructure.adapter.port.WebsiteAuthClient;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

/**
 * 官网账号中心 HTTP 客户端：改密时官网 E0401/E0406 统一映射为本地 E0406（原密码不正确）
 *
 * @author xiaolin
 */
public class WebsiteAuthClientTest {

    private HttpServer server;
    private WebsiteAuthClient client;
    private volatile String loginResponse;
    private volatile String changeResponse;
    private final AtomicInteger logoutCalls = new AtomicInteger();

    @Before
    public void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/auth/login", exchange -> respond(exchange, loginResponse));
        server.createContext("/api/auth/change_password", exchange -> respond(exchange, changeResponse));
        server.createContext("/api/auth/logout", exchange -> {
            logoutCalls.incrementAndGet();
            respond(exchange, "{\"code\":\"0000\",\"info\":\"已退出登录\",\"data\":null}");
        });
        server.start();
        client = new WebsiteAuthClient("http://127.0.0.1:" + server.getAddress().getPort(), 2000, 5000);
    }

    @After
    public void tearDown() {
        server.stop(0);
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Test
    public void changePassword_mapsWebsiteLoginE0401ToLocalE0406() {
        loginResponse = "{\"code\":\"E0401\",\"info\":\"用户名或密码错误\",\"data\":null}";
        changeResponse = "{\"code\":\"0000\",\"info\":\"成功\",\"data\":null}";
        try {
            client.changePassword("alice", "wrong999", "newPass12");
            fail("expected AppException");
        } catch (AppException e) {
            assertEquals(ResponseCode.E0406.getCode(), e.getCode());
            assertEquals(ResponseCode.E0406.getInfo(), e.getInfo());
        }
        assertEquals(0, logoutCalls.get());
    }

    @Test
    public void changePassword_mapsWebsiteChangeE0406ToLocalE0406() {
        loginResponse = "{\"code\":\"0000\",\"info\":\"成功\",\"data\":{\"token\":\"tmp-token\",\"user\":{\"uid\":\"u1\",\"username\":\"alice\",\"nickname\":\"Alice\",\"status\":1}}}";
        changeResponse = "{\"code\":\"E0406\",\"info\":\"原密码不正确\",\"data\":null}";
        try {
            client.changePassword("alice", "oldPass12", "newPass12");
            fail("expected AppException");
        } catch (AppException e) {
            assertEquals(ResponseCode.E0406.getCode(), e.getCode());
        }
    }

    @Test
    public void changePassword_succeedsAndLogsOutTemporarySession() {
        loginResponse = "{\"code\":\"0000\",\"info\":\"成功\",\"data\":{\"token\":\"tmp-token\",\"user\":{\"uid\":\"u1\",\"username\":\"alice\",\"nickname\":\"Alice\",\"status\":1}}}";
        changeResponse = "{\"code\":\"0000\",\"info\":\"密码已修改，请重新登录\",\"data\":null}";
        client.changePassword("alice", "oldPass12", "newPass12");
        assertEquals(1, logoutCalls.get());
    }
}
