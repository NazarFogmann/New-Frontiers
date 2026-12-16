// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class DependencyMetadataTest {
    private static String metadata() throws Exception {
        return Files.readString(Path.of("src/main/templates/META-INF/neoforge.mods.toml"));
    }

    @Test
    void createAndKotlinAreRequiredWhileSuperbWarfareIsOptional() throws Exception {
        String toml = metadata();
        assertRequired(toml, "create");
        assertOptional(toml, "superbwarfare");
        assertRequired(toml, "kotlinforforge");
        assertTrue(toml.contains("create_version_range"));
        assertTrue(toml.contains("superbwarfare_version_range"));
        assertTrue(toml.contains("kotlinforforge_version_range"));
    }

    private static void assertRequired(String toml, String modId) {
        String block = blockFor(toml, modId);
        assertTrue(block.contains("modId=\"" + modId + "\""), modId + " block missing");
        assertTrue(block.contains("type=\"required\""), modId + " must be required");
        assertTrue(block.contains("ordering=\"AFTER\""), modId + " must load after New Frontiers");
        assertFalse(block.contains("type=\"optional\""), modId + " must not be optional");
    }

    private static void assertOptional(String toml, String modId) {
        String block = blockFor(toml, modId);
        assertTrue(block.contains("modId=\"" + modId + "\""), modId + " block missing");
        assertTrue(block.contains("type=\"optional\""), modId + " must be optional");
        assertTrue(block.contains("ordering=\"AFTER\""), modId + " must load after New Frontiers");
    }

    private static String blockFor(String toml, String modId) {
        String marker = "modId=\"" + modId + "\"";
        int index = toml.indexOf(marker);
        assertTrue(index >= 0, modId + " metadata missing");
        int start = toml.lastIndexOf("[[dependencies.", index);
        int end = toml.indexOf("[[dependencies.", index);
        if (end < 0) {
            end = toml.length();
        }
        return toml.substring(Math.max(0, start), end);
    }
}
