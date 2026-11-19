package com.gitmov.core;

import org.junit.Test;
import static org.junit.Assert.*;

public class SearchRulesTest {
    @Test public void defaultsToApplicationAndBootstrapWildcards() {
        assertTrue(SearchRules.matches("src/application.yml", SearchRules.DEFAULT));
        assertTrue(SearchRules.matches("BOOTSTRAP-prod.properties", SearchRules.DEFAULT));
        assertFalse(SearchRules.matches("src/ordinary.yml", SearchRules.DEFAULT));
    }
    @Test public void commaSeparatesGlobRulesAndEmptyMeansAllFiles() {
        assertTrue(SearchRules.matches("config/app-settings.yaml", "*app*,*bootstrap*"));
        assertTrue(SearchRules.matches("config/bootstrap.properties", "*app*,*bootstrap*"));
        assertTrue(SearchRules.matches("any/file.txt", "  "));
        assertFalse(SearchRules.matches("other.txt", "*app*,*bootstrap*"));
    }
}
