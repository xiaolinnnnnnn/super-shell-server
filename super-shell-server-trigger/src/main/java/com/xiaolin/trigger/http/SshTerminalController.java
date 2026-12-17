package com.xiaolin.trigger.http;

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
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import java.util.List;

/**
 * SSH终端操作 HTTP 控制器
 * 提供终端会话的打开、原始I/O读写、大小调整、关闭等能力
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
        try {
            log.info("打开终端会话 connectionId={}", requestDTO.getConnectionId());

            int cols = requestDTO.getCols() != null ? requestDTO.getCols() : 120;
            int rows = requestDTO.getRows() != null ? requestDTO.getRows() : 24;

            TerminalSessionEntity entity;
            try {
                entity = sshTerminalDomainService.openTerminal(requestDTO.getConnectionId(), cols, rows);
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
                if (!sshConnectionDomainService.connect(requestDTO.getConnectionId())) {
                    throw lost;
                }
                entity = sshTerminalDomainService.openTerminal(requestDTO.getConnectionId(), cols, rows);
                log.info("自动重连后打开终端成功 connectionId={} sessionId={}",
                        requestDTO.getConnectionId(), entity.getSessionId());
            }

            // 等待 MOTD 积累完后 drain 缓冲区，作为 initialOutput 返回
            // 这样前端不依赖轮询获取初始输出，避免时序问题导致"有时显示有时不显示"
            String initialOutput = waitForInitialOutput(entity.getSessionId(), 2000);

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
        } catch (AppException e) {
            /*
             * 领域异常自带码与文案，直接透出。
             * E0003 走到这里说明「自动重连也没成功」，前端据此提示用户手动重连。
             */
            log.warn("打开终端会话失败 code={} info={}", e.getCode(), e.getInfo());
            return Response.<TerminalOpenResponseDTO>builder()
                    .code(e.getCode() == null ? ResponseCode.UN_ERROR.getCode() : e.getCode())
                    .info(e.getInfo() == null ? ResponseCode.UN_ERROR.getInfo() : e.getInfo())
                    .build();
        } catch (IllegalStateException | IllegalArgumentException e) {
            log.warn("打开终端会话参数错误: {}", e.getMessage());
            return Response.<TerminalOpenResponseDTO>builder()
                    .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                    .info(e.getMessage())
                    .build();
        } catch (Exception e) {
            log.error("打开终端会话失败", e);
            return Response.<TerminalOpenResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("打开终端失败: " + e.getMessage())
                    .build();
        }
    }

    /**
     * 等待并收集 Shell 初始输出（Last login + MOTD + prompt）
     * openTerminal 已等首数据+200ms，这里只需 drain 缓冲区
     * 不做换行符转换，xterm.js 自己处理 \r 和 \n
     */
    private String waitForInitialOutput(String sessionId, long timeoutMs) {
        // drain 缓冲区：openTerminal 已等待首数据+200ms，MOTD 应该已完整
        String output = sshTerminalDomainService.readTerminal(sessionId);
        if (output == null || output.isEmpty()) {
            return "";
        }

        // 额外 drain 一次，确保残余数据也拿到
        try {
            Thread.sleep(50);
        } catch (InterruptedException ignored) {
        }
        String more = sshTerminalDomainService.readTerminal(sessionId);
        if (more != null && !more.isEmpty()) {
            output += more;
        }

        return output;
    }

    @RequestMapping(value = "exec", method = RequestMethod.POST)
    public Response<TerminalExecResponseDTO> execCommand(@RequestBody TerminalExecRequestDTO requestDTO) {
        try {
            String output = sshTerminalDomainService.executeCommand(
                    requestDTO.getSessionId(), requestDTO.getCommand());

            TerminalExecResponseDTO response = TerminalExecResponseDTO.builder()
                    .output(output)
                    .build();

            return Response.<TerminalExecResponseDTO>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(response)
                    .build();
        } catch (IllegalArgumentException e) {
            log.warn("执行命令参数错误: {}", e.getMessage());
            return Response.<TerminalExecResponseDTO>builder()
                    .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                    .info(e.getMessage())
                    .build();
        } catch (Exception e) {
            log.error("执行命令失败 sessionId={}", requestDTO.getSessionId(), e);
            return Response.<TerminalExecResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("执行命令失败: " + e.getMessage())
                    .build();
        }
    }

    @RequestMapping(value = "write", method = RequestMethod.POST)
    public Response<Void> writeToTerminal(@RequestBody TerminalWriteRequestDTO requestDTO) {
        try {
            sshTerminalDomainService.writeTerminal(requestDTO.getSessionId(), requestDTO.getInput());
            return Response.<Void>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .build();
        } catch (IllegalArgumentException e) {
            log.warn("写入终端参数错误: {}", e.getMessage());
            return Response.<Void>builder()
                    .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                    .info(e.getMessage())
                    .build();
        } catch (Exception e) {
            log.error("写入终端失败 sessionId={}", requestDTO.getSessionId(), e);
            return Response.<Void>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("写入终端失败: " + e.getMessage())
                    .build();
        }
    }

    /**
     * 接口契约实现（无映射）：保留旧签名，供 api 层契约使用。
     */
    @Override
    public Response<TerminalReadResponseDTO> readFromTerminal(String sessionId) {
        return doReadTerminal(sessionId, null);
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
        return doReadTerminal(sessionId, cursor);
    }

    private Response<TerminalReadResponseDTO> doReadTerminal(String sessionId, Long cursor) {
        try {
            TerminalReadResultVO readResult = cursor == null
                    ? TerminalReadResultVO.builder()
                        .output(sshTerminalDomainService.readTerminal(sessionId))
                        .cursor(0L)
                        .state(TerminalReadResultVO.STATE_ALIVE)
                        .build()
                    : sshTerminalDomainService.readTerminal(sessionId, cursor);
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
        } catch (IllegalArgumentException e) {
            log.warn("读取终端参数错误: {}", e.getMessage());
            return Response.<TerminalReadResponseDTO>builder()
                    .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                    .info(e.getMessage())
                    .build();
        } catch (Exception e) {
            log.error("读取终端失败 sessionId={}", sessionId, e);
            return Response.<TerminalReadResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("读取终端失败: " + e.getMessage())
                    .build();
        }
    }

    @RequestMapping(value = "resize", method = RequestMethod.POST)
    public Response<Void> resizeTerminal(@RequestBody TerminalResizeRequestDTO requestDTO) {
        try {
            sshTerminalDomainService.resizeTerminal(
                    requestDTO.getSessionId(), requestDTO.getCols(), requestDTO.getRows());

            return Response.<Void>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .build();
        } catch (Exception e) {
            log.error("调整终端大小失败 sessionId={}", requestDTO.getSessionId(), e);
            return Response.<Void>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("调整终端大小失败: " + e.getMessage())
                    .build();
        }
    }

    @RequestMapping(value = "close", method = RequestMethod.POST)
    public Response<Void> closeTerminal(@RequestParam("sessionId") String sessionId) {
        try {
            log.info("关闭终端会话 sessionId={}", sessionId);
            sshTerminalDomainService.closeTerminal(sessionId);

            return Response.<Void>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .build();
        } catch (Exception e) {
            log.error("关闭终端会话失败 sessionId={}", sessionId, e);
            return Response.<Void>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("关闭终端会话失败: " + e.getMessage())
                    .build();
        }
    }


    /**
     * 当前存活的终端会话（前端心跳 / 运维排查用）。
     */
    @RequestMapping(value = "sessions", method = RequestMethod.GET)
    public Response<List<TerminalSessionVO>> listTerminalSessions() {
        try {
            return Response.<List<TerminalSessionVO>>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(sshTerminalDomainService.listTerminalSessions())
                    .build();
        } catch (Exception e) {
            log.error("查询终端会话列表失败", e);
            return Response.<List<TerminalSessionVO>>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("查询失败: " + e.getMessage())
                    .build();
        }
    }
}
