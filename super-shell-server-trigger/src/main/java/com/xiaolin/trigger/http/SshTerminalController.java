package com.xiaolin.trigger.http;

import cn.dev33.satoken.stp.StpUtil;
import com.xiaolin.api.ISshTerminalApi;
import com.xiaolin.api.dto.*;
import com.xiaolin.api.response.Response;
import com.xiaolin.domain.shell.model.entity.TerminalSessionEntity;
import com.xiaolin.domain.shell.model.valobj.TerminalReadResultVO;
import com.xiaolin.domain.shell.model.valobj.TerminalSessionVO;
import com.xiaolin.domain.shell.service.ISshConnectionService;
import com.xiaolin.domain.shell.service.ISshTerminalService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import com.xiaolin.trigger.http.handler.GlobalExceptionHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import java.util.List;

/**
 * SSH终端操作 HTTP 控制器
 * 提供终端会话的打开、原始I/O读写、大小调整、关闭等能力
 *
 * <p>业务异常与未知异常统一交由 {@link GlobalExceptionHandler} 转换。
 *
 * @author xiaolin
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/ssh/terminal")
@CrossOrigin(origins = "*")
public class SshTerminalController implements ISshTerminalApi {

    @Resource
    private ISshTerminalService sshTerminalDomainService;

    /** 打开终端时如果发现 SSH 连接已失效，用它自动重连一次 */
    @Resource
    private ISshConnectionService sshConnectionDomainService;

    @RequestMapping(value = "open", method = RequestMethod.POST)
    public Response<TerminalOpenResponseDTO> openTerminal(@RequestBody TerminalOpenRequestDTO requestDTO) {
        String userId = StpUtil.getLoginIdAsString();
        log.info("打开终端会话 connectionId={}", requestDTO.getConnectionId());

        int cols = requestDTO.getCols() != null ? requestDTO.getCols() : 120;
        int rows = requestDTO.getRows() != null ? requestDTO.getRows() : 24;

        TerminalSessionEntity entity;
        try {
            entity = sshTerminalDomainService.openTerminal(userId, requestDTO.getConnectionId(), cols, rows);
        } catch (AppException lost) {
            /* 只有「连接不可用」才值得重连一次；其它错误码（参数错 / 认证失败）重试没有意义 */
            if (!ResponseCode.E0003.getCode().equals(lost.getCode())) {
                throw lost;
            }
            /*
             * 连接掉了（含 TCP 半开的僵尸会话）：自动重连一次再开终端。
             * 用户视角是「点了重连/重新打开就能用」，而不是「重连成功但几秒后又断」。
             */
            log.warn("打开终端时发现 SSH 连接失效，尝试自动重连 connectionId={} reason={}",
                    requestDTO.getConnectionId(), lost.getInfo());
            if (!sshConnectionDomainService.connect(userId, requestDTO.getConnectionId())) {
                throw lost;
            }
            entity = sshTerminalDomainService.openTerminal(userId, requestDTO.getConnectionId(), cols, rows);
            log.info("自动重连后打开终端成功 connectionId={} sessionId={}",
                    requestDTO.getConnectionId(), entity.getSessionId());
        }

        // 等待 MOTD 积累完后 drain 缓冲区，作为 initialOutput 返回
        // 这样前端不依赖轮询获取初始输出，避免时序问题导致"有时显示有时不显示"
        String initialOutput = waitForInitialOutput(userId, entity.getSessionId());

        TerminalOpenResponseDTO response = TerminalOpenResponseDTO.builder()
                .sessionId(entity.getSessionId())
                .connectionId(entity.getConnectionId())
                .initialOutput(initialOutput)
                .build();

        return Response.<TerminalOpenResponseDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(response)
                .build();
    }

    /**
     * 等待并收集 Shell 初始输出（Last login + MOTD + prompt）
     */
    private String waitForInitialOutput(String userId, String sessionId) {
        // drain 缓冲区：openTerminal 已等待首数据+200ms，MOTD 应该已完整
        String output = sshTerminalDomainService.readTerminal(userId, sessionId);
        if (output == null || output.isEmpty()) {
            return "";
        }

        // 额外 drain 一次，确保残余数据也拿到
        try {
            Thread.sleep(50);
        } catch (InterruptedException ignored) {
        }
        String more = sshTerminalDomainService.readTerminal(userId, sessionId);
        if (more != null && !more.isEmpty()) {
            output += more;
        }

        return output;
    }

    @RequestMapping(value = "exec", method = RequestMethod.POST)
    public Response<TerminalExecResponseDTO> execCommand(@RequestBody TerminalExecRequestDTO requestDTO) {
        String userId = StpUtil.getLoginIdAsString();
        String output = sshTerminalDomainService.executeCommand(
                userId, requestDTO.getSessionId(), requestDTO.getCommand());

        TerminalExecResponseDTO response = TerminalExecResponseDTO.builder()
                .output(output)
                .build();

        return Response.<TerminalExecResponseDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(response)
                .build();
    }

    @RequestMapping(value = "write", method = RequestMethod.POST)
    public Response<Void> writeToTerminal(@RequestBody TerminalWriteRequestDTO requestDTO) {
        String userId = StpUtil.getLoginIdAsString();
        sshTerminalDomainService.writeTerminal(userId, requestDTO.getSessionId(), requestDTO.getInput());
        return Response.<Void>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .build();
    }

    /**
     * 接口契约实现（无映射）：保留旧签名，供 api 层契约使用。
     */
    @Override
    public Response<TerminalReadResponseDTO> readFromTerminal(String sessionId) {
        return doReadTerminal(StpUtil.getLoginIdAsString(), sessionId, null);
    }

    /**
     * 读取终端增量输出。
     *
     * <p>带上 {@code cursor} 时按游标读（不消费、可多读者），
     * 不带时沿用旧语义（读一次消费一次），返回里始终带着下一次的 cursor。
     */
    @RequestMapping(value = "read", method = RequestMethod.GET)
    public Response<TerminalReadResponseDTO> readFromTerminalWithCursor(
            @RequestParam("sessionId") String sessionId,
            @RequestParam(value = "cursor", required = false) Long cursor) {
        return doReadTerminal(StpUtil.getLoginIdAsString(), sessionId, cursor);
    }

    private Response<TerminalReadResponseDTO> doReadTerminal(String userId, String sessionId, Long cursor) {
        TerminalReadResultVO readResult = cursor == null
                ? TerminalReadResultVO.builder()
                    .output(sshTerminalDomainService.readTerminal(userId, sessionId))
                    .cursor(0L)
                    .state(TerminalReadResultVO.STATE_ALIVE)
                    .build()
                : sshTerminalDomainService.readTerminal(userId, sessionId, cursor);
        TerminalReadResponseDTO response = TerminalReadResponseDTO.builder()
                .output(readResult.getOutput() != null ? readResult.getOutput() : "")
                .cursor(readResult.getCursor())
                .state(readResult.getState())
                .reason(readResult.getReason())
                .build();
        return Response.<TerminalReadResponseDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(response)
                .build();
    }

    @RequestMapping(value = "resize", method = RequestMethod.POST)
    public Response<Void> resizeTerminal(@RequestBody TerminalResizeRequestDTO requestDTO) {
        String userId = StpUtil.getLoginIdAsString();
        sshTerminalDomainService.resizeTerminal(
                userId, requestDTO.getSessionId(), requestDTO.getCols(), requestDTO.getRows());

        return Response.<Void>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .build();
    }

    @RequestMapping(value = "close", method = RequestMethod.POST)
    public Response<Void> closeTerminal(@RequestParam("sessionId") String sessionId) {
        String userId = StpUtil.getLoginIdAsString();
        log.info("关闭终端会话 sessionId={}", sessionId);
        sshTerminalDomainService.closeTerminal(userId, sessionId);

        return Response.<Void>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .build();
    }

    /**
     * 当前用户存活的终端会话（前端心跳 / 运维排查用）。
     */
    @RequestMapping(value = "sessions", method = RequestMethod.GET)
    public Response<List<TerminalSessionVO>> listTerminalSessions() {
        String userId = StpUtil.getLoginIdAsString();
        return Response.<List<TerminalSessionVO>>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(sshTerminalDomainService.listTerminalSessions(userId))
                .build();
    }
}
