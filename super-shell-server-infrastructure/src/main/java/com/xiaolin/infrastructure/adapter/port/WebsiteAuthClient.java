package com.xiaolin.infrastructure.adapter.port;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.xiaolin.domain.business.adapter.port.IWebsiteAuthPort;
import com.xiaolin.domain.business.model.valobj.WebsiteAccountVO;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 官网账号中心 HTTP 客户端（本地 Java 后端是官网 API 的唯一调用方）
 *
 * <p>只传账号身份字段（username / password / nickname / uid），不传任何本地业务数据；
 * 日志只记录状态与业务码，不记录密码 / token / 请求体敏感字段。
 * 官网不可达、响应异常等统一抛 {@link AppException}（E0411 官网服务暂不可用），
 * 由领域层按业务场景决定离线回退或直接向上抛出。
 *
 * @author xiaolin
 */
@Slf4j
@Component
public class WebsiteAuthClient implements IWebsiteAuthPort {

    private static final String SUCCESS_CODE = "0000";

    private final RestClient restClient;

    public WebsiteAuthClient(
            @Value("${super-shell.website.base-url:http://127.0.0.1:3001}") String baseUrl,
            @Value("${super-shell.website.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${super-shell.website.read-timeout-ms:5000}") int readTimeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public WebsiteAccountVO register(String username, String password, String nickname) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", username);
        body.put("password", password);
        body.put("nickname", nickname);
        JSONObject data = post("/api/auth/register", body, null);
        return toAccount(data == null ? null : data.getJSONObject("user"));
    }

    @Override
    public WebsiteAccountVO login(String username, String password) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", username);
        body.put("password", password);
        JSONObject data = post("/api/auth/login", body, null);
        return toAccount(data == null ? null : data.getJSONObject("user"));
    }

    @Override
    public void changePassword(String username, String oldPassword, String newPassword) {
        String token;
        try {
            Map<String, Object> loginBody = new LinkedHashMap<>();
            loginBody.put("username", username);
            loginBody.put("password", oldPassword);
            JSONObject loginData = post("/api/auth/login", loginBody, null);
            token = loginData == null ? null : loginData.getString("token");
            if (StringUtils.isBlank(token)) {
                throw unavailable("官网登录未返回会话令牌", null);
            }
            Map<String, Object> changeBody = new LinkedHashMap<>();
            changeBody.put("oldPassword", oldPassword);
            changeBody.put("newPassword", newPassword);
            post("/api/auth/change_password", changeBody, token);
        } catch (AppException e) {
            // 官网改密流程中登录失败/原密码不符（E0401/E0406）统一语义为「原密码不正确」
            if (ResponseCode.E0401.getCode().equals(e.getCode())
                    || ResponseCode.E0406.getCode().equals(e.getCode())) {
                throw new AppException(ResponseCode.E0406.getCode(), ResponseCode.E0406.getInfo());
            }
            throw e;
        }
        // 临时会话用完即弃，登出失败不影响改密结果
        try {
            post("/api/auth/logout", Map.of(), token);
        } catch (RuntimeException e) {
            log.debug("官网临时会话登出失败：{}", e.getMessage());
        }
    }

    private JSONObject post(String path, Map<String, Object> body, String bearerToken) {
        String raw;
        try {
            raw = restClient.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .headers(headers -> {
                        if (StringUtils.isNotBlank(bearerToken)) {
                            headers.setBearerAuth(bearerToken);
                        }
                    })
                    .body(JSON.toJSONString(body))
                    .exchange((request, response) -> {
                        try (InputStream in = response.getBody()) {
                            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                        }
                    });
        } catch (RestClientException e) {
            throw unavailable("调用失败 path=" + path + " error=" + e.getMessage(), e);
        } catch (RuntimeException e) {
            throw unavailable("调用异常 path=" + path + " error=" + e.getMessage(), e);
        }
        return parseEnvelope(path, raw);
    }

    private JSONObject parseEnvelope(String path, String raw) {
        if (StringUtils.isBlank(raw)) {
            throw unavailable("响应为空 path=" + path, null);
        }
        JSONObject root;
        try {
            root = JSON.parseObject(raw);
        } catch (Exception e) {
            throw unavailable("响应解析失败 path=" + path + " error=" + e.getMessage(), e);
        }
        if (root == null) {
            throw unavailable("响应为空 path=" + path, null);
        }
        String code = root.getString("code");
        String info = root.getString("info");
        if (SUCCESS_CODE.equals(code)) {
            return root.getJSONObject("data");
        }
        log.warn("官网账号中心返回业务失败 path={} code={} info={}", path, code, info);
        switch (StringUtils.defaultString(code)) {
            case "E0401":
                throw new AppException(ResponseCode.E0401.getCode(), "用户名或密码错误");
            case "E0403":
                throw new AppException(ResponseCode.E0403.getCode(), "账号已被禁用");
            case "E0405":
                throw new AppException(ResponseCode.E0405.getCode(), ResponseCode.E0405.getInfo());
            case "E0406":
                throw new AppException(ResponseCode.E0406.getCode(), ResponseCode.E0406.getInfo());
            case "0002":
                throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(),
                        StringUtils.isBlank(info) ? ResponseCode.ILLEGAL_PARAMETER.getInfo() : info);
            default:
                throw unavailable("返回异常 path=" + path + " code=" + code + " info=" + info, null);
        }
    }

    private WebsiteAccountVO toAccount(JSONObject user) {
        if (user == null || StringUtils.isBlank(user.getString("uid"))) {
            throw unavailable("账号信息缺失", null);
        }
        return WebsiteAccountVO.builder()
                .uid(user.getString("uid"))
                .username(user.getString("username"))
                .nickname(user.getString("nickname"))
                .status(user.getInteger("status"))
                .build();
    }

    private AppException unavailable(String detail, Throwable cause) {
        log.warn("官网账号中心不可用：{}", detail);
        if (cause == null) {
            return new AppException(ResponseCode.E0411.getCode(), ResponseCode.E0411.getInfo());
        }
        return new AppException(ResponseCode.E0411.getCode(), ResponseCode.E0411.getInfo(), cause);
    }

}
