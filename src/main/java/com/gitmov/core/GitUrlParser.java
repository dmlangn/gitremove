package com.gitmov.core;

import java.net.URI;
import java.net.URISyntaxException;

public final class GitUrlParser {
    private GitUrlParser() { }

    public static String normalize(String input) {
        if (input == null || input.trim().isEmpty()) {
            throw new IllegalArgumentException("仓库 URL 不能为空");
        }
        String value = input.trim();
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (scheme == null || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
                throw new IllegalArgumentException("首版只支持 HTTP/HTTPS 仓库 URL");
            }
            if (uri.getHost() == null) throw new IllegalArgumentException("仓库 URL 缺少主机名");
            if (uri.getUserInfo() != null) throw new IllegalArgumentException("请不要把用户名或密码写入仓库 URL");
            if (uri.getPath() != null && uri.getPath().contains("/-/")) {
                throw new IllegalArgumentException("请输入仓库 URL，而不是分支或文件页面 URL");
            }
            while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
            if (value.endsWith(".git")) value = value.substring(0, value.length() - 4);
            return value;
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("仓库 URL 格式无效", e);
        }
    }
}
