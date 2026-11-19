package com.gitmov.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class SearchRules {
    public static final String DEFAULT = "*application*,*bootstrap*";
    private SearchRules() { }
    public static List<Pattern> compile(String rules) {
        List<Pattern> result = new ArrayList<Pattern>();
        if (rules == null || rules.trim().isEmpty()) return result;
        for (String raw : rules.split(",")) {
            String rule = raw.trim();
            if (rule.isEmpty()) continue;
            StringBuilder regex = new StringBuilder("(?i)^");
            for (int i = 0; i < rule.length(); i++) {
                char c = rule.charAt(i);
                if (c == '*') regex.append(".*");
                else if (c == '?') regex.append('.');
                else {
                    regex.append(Pattern.quote(String.valueOf(c)));
                }
            }
            regex.append("$");
            result.add(Pattern.compile(regex.toString()));
        }
        return result;
    }
    public static boolean matches(String relativePath, String rules) {
        List<Pattern> patterns = compile(rules);
        if (patterns.isEmpty()) return true;
        String path = relativePath == null ? "" : relativePath.replace((char) 92, '/').toLowerCase(Locale.ROOT);
        for (Pattern pattern : patterns) if (pattern.matcher(path).matches()) return true;
        return false;
    }
}
