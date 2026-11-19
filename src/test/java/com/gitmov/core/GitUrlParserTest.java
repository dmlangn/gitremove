package com.gitmov.core;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class GitUrlParserTest {
    @Test
    public void normalizesCloneUrl() {
        assertEquals("https://git.example.com/group/project", GitUrlParser.normalize("https://git.example.com/group/project.git/"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsBranchPage() {
        GitUrlParser.normalize("https://git.example.com/group/project/-/tree/main");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsSshForFirstVersion() {
        GitUrlParser.normalize("git@git.example.com:group/project.git");
    }
}
