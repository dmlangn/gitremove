package com.gitmov.core;

import com.gitmov.model.RefInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public final class RefParser {
    private RefParser() { }

    public static List<RefInfo> localRefs(String output) {
        List<RefInfo> result = new ArrayList<RefInfo>();
        if (output == null) return result;
        String[] lines = output.split("\\r?\\n");
        for (String line : lines) {
            // Older builds used a literal "\\t" in the Git format string.
            line = line.replace("\\t", " ");
            String[] parts = line.trim().split("\\s+", 2);
            if (parts.length != 2) continue;
            String ref = parts[1];
            if (ref.endsWith("^{}")) continue;
            if (ref.startsWith("refs/heads/")) {
                result.add(new RefInfo(ref.substring("refs/heads/".length()), parts[0], RefInfo.Type.BRANCH));
            } else if (ref.startsWith("refs/tags/")) {
                result.add(new RefInfo(ref.substring("refs/tags/".length()), parts[0], RefInfo.Type.TAG));
            }
        }
        sort(result);
        return result;
    }

    public static java.util.Map<String, String> remoteRefs(String output) {
        java.util.Map<String, String> result = new java.util.LinkedHashMap<String, String>();
        if (output == null) return result;
        for (String line : output.split("\\r?\\n")) {
            String[] parts = line.trim().split("\\s+", 2);
            if (parts.length != 2 || parts[1].endsWith("^{}")) continue;
            result.put(parts[1], parts[0]);
        }
        return result;
    }

    private static void sort(List<RefInfo> refs) {
        Collections.sort(refs, new Comparator<RefInfo>() {
            @Override public int compare(RefInfo a, RefInfo b) {
                int type = a.getType().compareTo(b.getType());
                return type != 0 ? type : a.getName().compareToIgnoreCase(b.getName());
            }
        });
    }
}
