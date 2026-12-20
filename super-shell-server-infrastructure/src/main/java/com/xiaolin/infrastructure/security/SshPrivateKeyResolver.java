package com.xiaolin.infrastructure.security;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

/**
 * 私钥来源解析：把「私钥文本」或「私钥文件绝对路径」统一解析成私钥文本。
 *
 * <p>为什么需要它：
 * 前端表单允许两种填写方式——直接粘贴私钥内容，或填一个本机绝对路径（也可以点上传按钮读文件）。
 * 后者在浏览器里拿不到文件内容，只能把路径交给本地服务去读。
 * 以前后端不加区分地把入参当成私钥字节喂给 JSch，路径字符串变成非法密钥，
 * 于是「密钥登录永远失败」。
 *
 * <p>支持 {@code ~} 展开（Windows 下也认 {@code ~/.ssh/id_ed25519}），
 * 相对路径按「用户主目录」解析，避免前端传 {@code .ssh/id_rsa} 时找不到文件。
 */
@Slf4j
public final class SshPrivateKeyResolver {

    /** 常见私钥文件头（PEM / OpenSSH / PuTTY 均为纯文本） */
    private static final String[] KEY_MARKERS = {
            "PRIVATE KEY", "BEGIN RSA PRIVATE KEY", "BEGIN DSA PRIVATE KEY",
            "BEGIN EC PRIVATE KEY", "PuTTY-User-Key-File"
    };

    private SshPrivateKeyResolver() {
    }

    /**
     * 解析私钥来源。
     *
     * @param keyOrPath 私钥文本，或私钥文件路径（支持 {@code ~}）；空表示未提供
     * @return 私钥文本；入参为空时返回 null
     * @throws IllegalArgumentException 路径不存在 / 不可读 / 内容不是私钥（消息可直接展示给用户）
     */
    public static String resolve(String keyOrPath) {
        if (keyOrPath == null || keyOrPath.isBlank()) {
            return null;
        }
        String value = keyOrPath.trim();

        // 1. 已经是私钥文本（粘贴的内容 / 上传读取到的内容）
        if (looksLikeKeyContent(value)) {
            return normalize(value);
        }

        // 2. 当路径处理：先展开 ~，再按「绝对路径 → 用户主目录 → 当前工作目录」依次找
        Path path = locate(value);
        if (path == null) {
            /*
             * 既不是私钥文本也不是存在的文件。
             * 这种情况绝大多数是「路径写错」或「文件不在本机」，直接点明，
             * 不要让用户去猜 "Auth fail"。
             */
            throw new IllegalArgumentException("私钥文件不存在或无法读取，请检查路径是否正确");
        }
        try {
            String content = Files.readString(path, StandardCharsets.UTF_8);
            if (!looksLikeKeyContent(content)) {
                throw new IllegalArgumentException("该文件不是有效的 SSH 私钥，请重新选择");
            }
            log.info("已从文件读取私钥 path={}", path);
            return normalize(content);
        } catch (IOException e) {
            log.warn("读取私钥文件失败 path={} error={}", path, e.getMessage());
            throw new IllegalArgumentException("读取私钥文件失败，请检查文件权限");
        }
    }

    /** 是否是私钥文本（不看内容是否有效，只看特征） */
    public static boolean looksLikeKeyContent(String value) {
        if (value == null) {
            return false;
        }
        String upper = value.toUpperCase(Locale.ROOT);
        for (String marker : KEY_MARKERS) {
            if (upper.contains(marker.toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 统一换行符并补齐结尾换行。
     *
     * <p>Windows 下用记事本复制私钥会得到 CRLF，部分解析器对行尾敏感；
     * 末尾换行也有助于 OpenSSH 格式的 base64 分块解析。
     */
    private static String normalize(String content) {
        String normalized = content.replace("\r\n", "\n").replace('\r', '\n').trim();
        return normalized.endsWith("\n") ? normalized : normalized + "\n";
    }

    private static Path locate(String raw) {
        for (String candidate : candidates(raw)) {
            try {
                Path path = Paths.get(candidate);
                if (Files.isRegularFile(path) && Files.isReadable(path)) {
                    return path;
                }
            } catch (InvalidPathException e) {
                log.debug("私钥路径非法，跳过：{}", candidate);
            }
        }
        return null;
    }

    private static String[] candidates(String raw) {
        String expanded = expandHome(raw);
        String home = System.getProperty("user.home", "");
        String workDir = System.getProperty("user.dir", ".");
        /*
         * 绝对路径只用原值，绝不能再拼主目录：
         * Paths.get("C:\Users\me", "C:\Users\me\id_rsa") 在 Windows 上会抛
         * "Illegal char <:>"，这正是「填绝对路径反而报错」的根源。
         */
        if (isAbsolute(expanded)) {
            return new String[]{expanded};
        }
        // 相对路径按「主目录 → 工作目录」依次尝试，对齐 ssh 客户端把 ~/.ssh 当默认目录的习惯
        return new String[]{
                Paths.get(home, expanded).toString(),
                Paths.get(workDir, expanded).toString(),
                expanded
        };
    }

    private static boolean isAbsolute(String value) {
        try {
            return Paths.get(value).isAbsolute();
        } catch (InvalidPathException e) {
            return false;
        }
    }

    /** 展开开头的 ~ 与 ~user（只处理 ~ 与当前用户，够覆盖日常用法） */
    private static String expandHome(String raw) {
        if (!raw.startsWith("~")) {
            return raw;
        }
        String home = System.getProperty("user.home", "");
        if (raw.equals("~")) {
            return home;
        }
        if (raw.startsWith("~/") || raw.startsWith("~\\")) {
            return Paths.get(home, raw.substring(2)).toString();
        }
        return raw;
    }
}
