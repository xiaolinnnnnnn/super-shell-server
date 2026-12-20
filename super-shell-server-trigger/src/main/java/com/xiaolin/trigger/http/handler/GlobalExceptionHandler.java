package com.xiaolin.trigger.http.handler;

import cn.dev33.satoken.exception.DisableServiceException;
import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.NotPermissionException;
import cn.dev33.satoken.exception.NotRoleException;
import com.xiaolin.api.response.Response;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 全局异常处理：统一映射未登录（401）、无权限（403）与未捕获异常
 *
 * @author xiaolin
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(NotLoginException.class)
    public ResponseEntity<Response<Void>> handleNotLogin(NotLoginException e) {
        log.warn("未登录访问：{}", e.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Response.<Void>builder()
                        .code(ResponseCode.E0401.getCode())
                        .info(ResponseCode.E0401.getInfo())
                        .build());
    }

    @ExceptionHandler({NotRoleException.class, NotPermissionException.class, DisableServiceException.class})
    public ResponseEntity<Response<Void>> handleForbidden(Exception e) {
        log.warn("无权限访问：{}", e.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Response.<Void>builder()
                        .code(ResponseCode.E0403.getCode())
                        .info(ResponseCode.E0403.getInfo())
                        .build());
    }

    @ExceptionHandler(AppException.class)
    public ResponseEntity<Response<Void>> handleAppException(AppException e) {
        String code = e.getCode() == null ? ResponseCode.UN_ERROR.getCode() : e.getCode();
        String info = e.getInfo() == null ? ResponseCode.UN_ERROR.getInfo() : e.getInfo();
        HttpStatus status = HttpStatus.OK;
        if (ResponseCode.E0401.getCode().equals(code)) {
            status = HttpStatus.UNAUTHORIZED;
        } else if (ResponseCode.E0403.getCode().equals(code)) {
            status = HttpStatus.FORBIDDEN;
        }
        log.warn("业务异常 code={} info={}", code, info);
        return ResponseEntity.status(status)
                .body(Response.<Void>builder().code(code).info(info).build());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Response<Void>> handleIllegalArgument(IllegalArgumentException e) {
        log.warn("请求参数有误：{}", e.getMessage());
        return ResponseEntity.ok(Response.<Void>builder()
                .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                .info(e.getMessage())
                .build());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Response<Void>> handleException(Exception e) {
        log.error("未捕获异常", e);
        return ResponseEntity.ok(Response.<Void>builder()
                .code(ResponseCode.UN_ERROR.getCode())
                .info(ResponseCode.UN_ERROR.getInfo())
                .build());
    }

}
