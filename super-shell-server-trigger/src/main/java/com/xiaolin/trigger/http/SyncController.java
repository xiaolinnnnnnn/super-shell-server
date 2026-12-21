package com.xiaolin.trigger.http;

import cn.dev33.satoken.stp.StpUtil;
import com.xiaolin.api.ISyncApi;
import com.xiaolin.api.dto.SyncVersionResponseDTO;
import com.xiaolin.api.response.Response;
import com.xiaolin.domain.sync.model.valobj.DataVersion;
import com.xiaolin.domain.sync.service.ISyncVersionService;
import com.xiaolin.types.enums.ResponseCode;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 服务健康检查与数据版本 HTTP 入口
 *
 * <p>{@code /api/health} 不需要登录（不在 /api/v1/** 拦截范围内），
 * 供客户端「先启动前端、后启动后端」时探测连接恢复；
 * {@code /api/v1/sync/version} 返回当前登录用户各数据域的内容指纹，供客户端热更新。
 *
 * @author xiaolin
 */
@RestController
@CrossOrigin(origins = "*")
public class SyncController implements ISyncApi {

    @Resource
    private ISyncVersionService syncVersionService;

    @RequestMapping(value = "/api/health", method = RequestMethod.GET)
    @Override
    public Response<Map<String, Object>> health() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("status", "UP");
        data.put("time", System.currentTimeMillis());
        return Response.<Map<String, Object>>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(data)
                .build();
    }

    @RequestMapping(value = "/api/v1/sync/version", method = RequestMethod.GET)
    @Override
    public Response<SyncVersionResponseDTO> version() {
        String userId = StpUtil.getLoginIdAsString();
        DataVersion version = syncVersionService.queryVersion(userId);
        return Response.<SyncVersionResponseDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(SyncVersionResponseDTO.builder()
                        .revision(version.getRevision())
                        .sections(version.getSections())
                        .build())
                .build();
    }

}
