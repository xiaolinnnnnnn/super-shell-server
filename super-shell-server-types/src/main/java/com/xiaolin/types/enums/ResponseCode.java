package com.xiaolin.types.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@AllArgsConstructor
@NoArgsConstructor
@Getter
public enum ResponseCode {

    SUCCESS("0000", "成功"),
    UN_ERROR("0001", "操作失败，请稍后重试"),
    ILLEGAL_PARAMETER("0002", "请求参数有误，请检查后重试"),
    NOT_FOUND_METHOD("0003", "请求的服务不存在"),

    E0001("E0001", "智能体不可用，请重新选择"),
    E0002("E0002", "智能体配置暂不可用"),
    E0003("E0003", "SSH 连接已断开"),
    E0004("E0004", "尚未配置模型，请先到设置中配置模型"),

    E0401("E0401", "登录已失效，请重新登录"),
    E0403("E0403", "无权限访问"),
    E0404("E0404", "资源不存在或无权访问"),
    E0405("E0405", "用户名已存在"),
    E0406("E0406", "原密码不正确"),
    E0410("E0410", "该账号已在官网存在，请输入官网密码完成绑定"),
    E0411("E0411", "官网服务暂不可用，请联网后重试"),

    ;

    private String code;
    private String info;

}
