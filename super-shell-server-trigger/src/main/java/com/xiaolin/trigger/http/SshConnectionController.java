package com.xiaolin.trigger.http;

import com.xiaolin.api.ISshConnectionApi;
import com.xiaolin.api.dto.SshConnectionRequestDTO;
import com.xiaolin.api.dto.SshConnectionResponseDTO;
import com.xiaolin.api.response.Response;
import com.xiaolin.domain.shell.model.entity.SshConnectionConfigEntity;
import com.xiaolin.domain.shell.model.entity.SshConnectionEntity;
import com.xiaolin.domain.shell.model.valobj.AuthTypeEnum;
import com.xiaolin.domain.shell.model.valobj.ConnectionStatusEnum;
import com.xiaolin.domain.shell.model.valobj.SshConnectionProbeVO;
import com.xiaolin.domain.shell.service.ISshConnectionService;
import com.xiaolin.types.enums.ResponseCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;

/**
 * SSH连接管理 HTTP控制器
 *
 * @author xiaolin
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/ssh")
@CrossOrigin(origins = "*")
public class SshConnectionController implements ISshConnectionApi {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Resource
    private ISshConnectionService sshConnectionDomainService;

    @RequestMapping(value = "create_connection", method = RequestMethod.POST)
    @Override
    public Response<SshConnectionResponseDTO> createConnection(@RequestBody SshConnectionRequestDTO requestDTO) {
        try {
            log.info("创建SSH连接 name={} host={}", requestDTO.getConnectionName(), requestDTO.getHost());

            SshConnectionEntity entity = toEntity(requestDTO);
            SshConnectionConfigEntity configEntity = toConfigEntity(requestDTO);

            sshConnectionDomainService.createConnection(entity, configEntity);

            return Response.<SshConnectionResponseDTO>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(toResponseDTO(entity))
                    .build();
        } catch (IllegalArgumentException e) {
            log.warn("创建SSH连接参数错误: {}", e.getMessage());
            return Response.<SshConnectionResponseDTO>builder()
                    .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                    .info(e.getMessage())
                    .build();
        } catch (Exception e) {
            log.error("创建SSH连接失败", e);
            return Response.<SshConnectionResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    @RequestMapping(value = "update_connection", method = RequestMethod.POST)
    @Override
    public Response<SshConnectionResponseDTO> updateConnection(@RequestBody SshConnectionRequestDTO requestDTO) {
        try {
            log.info("更新SSH连接 connectionId={}", requestDTO.getConnectionId());

            SshConnectionEntity entity = toEntity(requestDTO);
            SshConnectionConfigEntity configEntity = toConfigEntity(requestDTO);

            sshConnectionDomainService.updateConnection(entity, configEntity);

            // 查询更新后的完整数据返回
            SshConnectionEntity updated = sshConnectionDomainService.getConnection(entity.getConnectionId());

            return Response.<SshConnectionResponseDTO>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(toResponseDTO(updated))
                    .build();
        } catch (IllegalArgumentException e) {
            log.warn("更新SSH连接参数错误: {}", e.getMessage());
            return Response.<SshConnectionResponseDTO>builder()
                    .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                    .info(e.getMessage())
                    .build();
        } catch (Exception e) {
            log.error("更新SSH连接失败 connectionId={}", requestDTO.getConnectionId(), e);
            return Response.<SshConnectionResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    @RequestMapping(value = "delete_connection", method = RequestMethod.POST)
    @Override
    public Response<Void> deleteConnection(@RequestParam("connectionId") String connectionId) {
        try {
            log.info("删除SSH连接 connectionId={}", connectionId);
            sshConnectionDomainService.deleteConnection(connectionId);

            return Response.<Void>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .build();
        } catch (IllegalArgumentException e) {
            log.warn("删除SSH连接参数错误: {}", e.getMessage());
            return Response.<Void>builder()
                    .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                    .info(e.getMessage())
                    .build();
        } catch (Exception e) {
            log.error("删除SSH连接失败 connectionId={}", connectionId, e);
            return Response.<Void>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    @RequestMapping(value = "get_connection", method = RequestMethod.GET)
    @Override
    public Response<SshConnectionResponseDTO> getConnection(@RequestParam("connectionId") String connectionId) {
        try {
            log.info("查询SSH连接 connectionId={}", connectionId);
            SshConnectionEntity entity = sshConnectionDomainService.getConnection(connectionId);

            if (entity == null) {
                return Response.<SshConnectionResponseDTO>builder()
                        .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                        .info("连接不存在")
                        .build();
            }

            return Response.<SshConnectionResponseDTO>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(toResponseDTO(entity))
                    .build();
        } catch (Exception e) {
            log.error("查询SSH连接失败 connectionId={}", connectionId, e);
            return Response.<SshConnectionResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    @RequestMapping(value = "connection_list", method = RequestMethod.GET)
    @Override
    public Response<List<SshConnectionResponseDTO>> getConnectionList(@RequestParam(value = "userId", defaultValue = "default") String userId) {
        try {
            log.info("查询SSH连接列表 userId={}", userId);
            List<SshConnectionEntity> entities = sshConnectionDomainService.getConnectionList(userId);

            // 同步实际的连接状态
            List<SshConnectionResponseDTO> dtoList = entities.stream()
                    .map(entity -> {
                        // 检查实际的 SSH 连接状态
                        boolean actuallyConnected = sshConnectionDomainService.isConnected(entity.getConnectionId());
                        if (actuallyConnected && entity.getStatus() != ConnectionStatusEnum.CONNECTED) {
                            entity.setStatus(ConnectionStatusEnum.CONNECTED);
                        } else if (!actuallyConnected && entity.getStatus() == ConnectionStatusEnum.CONNECTED) {
                            entity.setStatus(ConnectionStatusEnum.DISCONNECTED);
                        }
                        return toResponseDTO(entity);
                    })
                    .collect(Collectors.toList());

            return Response.<List<SshConnectionResponseDTO>>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(dtoList)
                    .build();
        } catch (Exception e) {
            log.error("查询SSH连接列表失败 userId={}", userId, e);
            return Response.<List<SshConnectionResponseDTO>>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    /**
     * 测试连接：只验证可达与认证，不改连接状态、不留常驻会话。
     *
     * <p>支持两种入参：
     * <ul>
     *   <li>只带 host/port/username/认证信息（表单还没保存）——直接用参数探活；</li>
     *   <li>带 connectionId（列表里点「测试」）——按库里配置探活。</li>
     * </ul>
     */
    @RequestMapping(value = "test", method = RequestMethod.POST)
    public Response<SshConnectionProbeVO> testConnection(@RequestBody SshConnectionRequestDTO requestDTO) {
        try {
            SshConnectionProbeVO probe;
            boolean hasConnectionId = requestDTO.getConnectionId() != null && !requestDTO.getConnectionId().isBlank();
            boolean noCredential = isBlank(requestDTO.getPassword()) && isBlank(requestDTO.getPrivateKey());
            if (hasConnectionId && (requestDTO.getHost() == null || noCredential)) {
                probe = sshConnectionDomainService.testConnection(requestDTO.getConnectionId());
            } else {
                probe = sshConnectionDomainService.testConnection(
                        toEntity(requestDTO), toConfigEntity(requestDTO));
            }
            return Response.<SshConnectionProbeVO>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(probe.getMessage())
                    .data(probe)
                    .build();
        } catch (IllegalArgumentException e) {
            log.warn("测试连接参数错误: {}", e.getMessage());
            return Response.<SshConnectionProbeVO>builder()
                    .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                    .info(e.getMessage())
                    .build();
        } catch (Exception e) {
            log.error("测试连接失败", e);
            return Response.<SshConnectionProbeVO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("测试连接失败: " + e.getMessage())
                    .build();
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @RequestMapping(value = "connect", method = RequestMethod.POST)
    @Override
    public Response<Void> connect(@RequestParam("connectionId") String connectionId) {
        try {
            log.info("建立SSH连接 connectionId={}", connectionId);
            boolean success = sshConnectionDomainService.connect(connectionId);

            if (success) {
                return Response.<Void>builder()
                        .code(ResponseCode.SUCCESS.getCode())
                        .info("连接成功")
                        .build();
            } else {
                return Response.<Void>builder()
                        .code(ResponseCode.UN_ERROR.getCode())
                        .info("连接失败，请检查主机地址、端口和认证信息")
                        .build();
            }
        } catch (IllegalArgumentException e) {
            log.warn("建立SSH连接参数错误: {}", e.getMessage());
            return Response.<Void>builder()
                    .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                    .info(e.getMessage())
                    .build();
        } catch (Exception e) {
            log.error("建立SSH连接失败 connectionId={}", connectionId, e);
            return Response.<Void>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("连接失败: " + e.getMessage())
                    .build();
        }
    }

    @RequestMapping(value = "disconnect", method = RequestMethod.POST)
    @Override
    public Response<Void> disconnect(@RequestParam("connectionId") String connectionId) {
        try {
            log.info("断开SSH连接 connectionId={}", connectionId);
            sshConnectionDomainService.disconnect(connectionId);

            return Response.<Void>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info("已断开连接")
                    .build();
        } catch (Exception e) {
            log.error("断开SSH连接失败 connectionId={}", connectionId, e);
            return Response.<Void>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("断开连接失败: " + e.getMessage())
                    .build();
        }
    }

    // ========== DTO <-> Entity 转换 ==========

    private SshConnectionEntity toEntity(SshConnectionRequestDTO dto) {
        return SshConnectionEntity.builder()
                .connectionId(dto.getConnectionId())
                .connectionName(dto.getConnectionName())
                .host(dto.getHost())
                .port(dto.getPort())
                .username(dto.getUsername())
                .authType(dto.getAuthType() != null ? AuthTypeEnum.fromCode(dto.getAuthType()) : AuthTypeEnum.PASSWORD)
                .password(dto.getPassword())
                .privateKey(dto.getPrivateKey())
                .privateKeyPassphrase(dto.getPrivateKeyPassphrase())
                .userId(dto.getUserId())
                .build();
    }

    private SshConnectionConfigEntity toConfigEntity(SshConnectionRequestDTO dto) {
        return SshConnectionConfigEntity.builder()
                .connectTimeout(dto.getConnectTimeout())
                .keepaliveInterval(dto.getKeepaliveInterval())
                .startupCommand(dto.getStartupCommand())
                .compression(dto.getCompression())
                .strictHostKeyCheck(dto.getStrictHostKeyCheck())
                .build();
    }

    private SshConnectionResponseDTO toResponseDTO(SshConnectionEntity entity) {
        return SshConnectionResponseDTO.builder()
                .connectionId(entity.getConnectionId())
                .connectionName(entity.getConnectionName())
                .host(entity.getHost())
                .port(entity.getPort())
                .username(entity.getUsername())
                .authType(entity.getAuthType() != null ? entity.getAuthType().getCode() : null)
                .privateKeyPath(entity.getPrivateKeyPath())
                .hasPrivateKey(entity.getPrivateKey() != null && !entity.getPrivateKey().isBlank())
                .hasPassword(entity.getPassword() != null && !entity.getPassword().isBlank())
                .status(entity.getStatus() != null ? entity.getStatus().getCode() : null)
                .encrypted(entity.getEncrypted())
                .userId(entity.getUserId())
                .createdAt(entity.getCreatedAt() != null ? entity.getCreatedAt().format(FMT) : null)
                .updatedAt(entity.getUpdatedAt() != null ? entity.getUpdatedAt().format(FMT) : null)
                .build();
    }

}
