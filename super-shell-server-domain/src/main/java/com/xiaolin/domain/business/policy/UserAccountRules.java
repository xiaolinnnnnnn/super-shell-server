package com.xiaolin.domain.business.policy;

import org.apache.commons.lang3.StringUtils;

import java.util.UUID;

/**
 * 用户账号规则（用户名、昵称、密码校验与用户ID生成）
 *
 * @author xiaolin
 */
public final class UserAccountRules {

    private static final int USERNAME_MIN = 3;
    private static final int USERNAME_MAX = 16;
    private static final int NICKNAME_MAX = 32;
    private static final int PASSWORD_MIN = 6;
    private static final int PASSWORD_MAX = 18;
    private static final String USERNAME_PATTERN = "^[A-Za-z0-9_.-]+$";

    private UserAccountRules() {
    }

    public static String validateUsername(String username) {
        if (StringUtils.isBlank(username)) {
            throw new IllegalArgumentException("用户名不能为空");
        }
        String trimmed = username.trim();
        if (trimmed.length() < USERNAME_MIN || trimmed.length() > USERNAME_MAX) {
            throw new IllegalArgumentException("用户名长度需为 3~16 个字符");
        }
        if (!trimmed.matches(USERNAME_PATTERN)) {
            throw new IllegalArgumentException("用户名只能包含字母、数字、下划线、点和短横线");
        }
        return trimmed;
    }

    public static String validateNickname(String nickname) {
        if (StringUtils.isBlank(nickname)) {
            throw new IllegalArgumentException("昵称不能为空");
        }
        String trimmed = nickname.trim();
        if (trimmed.length() > NICKNAME_MAX) {
            throw new IllegalArgumentException("昵称长度不能超过 32 个字符");
        }
        return trimmed;
    }

    public static void validatePassword(String password) {
        if (StringUtils.isBlank(password)) {
            throw new IllegalArgumentException("密码不能为空");
        }
        if (password.length() < PASSWORD_MIN || password.length() > PASSWORD_MAX) {
            throw new IllegalArgumentException("密码长度需为 6~18 个字符");
        }
        if (!containsLetter(password) || !containsDigit(password)) {
            throw new IllegalArgumentException("密码必须同时包含字母和数字");
        }
    }

    private static boolean containsLetter(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsDigit(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9') {
                return true;
            }
        }
        return false;
    }

    public static String newUserId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

}
