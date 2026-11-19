package com.gitmov.core;

import com.gitmov.model.RefInfo;
import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

public class RefParserTest {
    @Test
    public void parsesHeadsAndTagsAndSkipsPeeledTag() {
        String output = "a111 refs/heads/main\n"
                + "b222 refs/heads/release/v1\n"
                + "c333 refs/tags/v1\n"
                + "d444 refs/tags/v1^{}\n";
        List<RefInfo> refs = RefParser.localRefs(output);
        assertEquals(3, refs.size());
        Map<String, String> remote = RefParser.remoteRefs(output);
        assertEquals("a111", remote.get("refs/heads/main"));
        assertEquals("c333", remote.get("refs/tags/v1"));
    }

    @Test
    public void acceptsLegacyLiteralTabSeparator() {
        List<RefInfo> refs = RefParser.localRefs("a111\\trefs/heads/main\n");
        assertEquals(1, refs.size());
        assertEquals("main", refs.get(0).getName());
    }

    @Test
    public void parsesEmptyRemoteOutputWithoutThrowing() {
        assertEquals(0, RefParser.remoteRefs("").size());
    }
}
