package com.xiaolin.domain.business.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 用户状态枚举
 *
 * @author xiaolin
 */
@Getter
@AllArgsConstructor
public enum UserStatusEnum {

    DISABLED(0, "禁用"),
    ENABLED(1, "启用");

    private final int code;
    private final String desc;

    public static UserStatusEnum fromCode(Integer code) {
        if (code != null) {
            for (UserStatusEnum value : values()) {
                if (value.code == code) {
                    return value;
                }
            }
        }
        return ENABLED;
    }

}
