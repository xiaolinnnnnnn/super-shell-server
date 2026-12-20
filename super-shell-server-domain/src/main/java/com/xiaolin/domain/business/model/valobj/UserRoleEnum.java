package com.xiaolin.domain.business.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 用户角色枚举
 *
 * @author xiaolin
 */
@Getter
@AllArgsConstructor
public enum UserRoleEnum {

    ADMIN("admin", "管理员"),
    USER("user", "普通用户");

    private final String code;
    private final String desc;

    public static UserRoleEnum fromCode(String code) {
        if (code != null) {
            for (UserRoleEnum value : values()) {
                if (value.code.equalsIgnoreCase(code.trim())) {
                    return value;
                }
            }
        }
        return USER;
    }

}
