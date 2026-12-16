// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.protection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SuperbWarfareExplosionProtectionTest {
    @Test
    void explosionHookIsPinnedToSupportedSuperbWarfareVersion() {
        assertEquals("0.8.9.2", SuperbWarfareExplosionProtection.SUPPORTED_VERSION);
        assertTrue(SuperbWarfareExplosionProtection.supportedVersion("0.8.9.2"));
        assertTrue(SuperbWarfareExplosionProtection.supportedVersion("v0.8.9.2"));
        assertTrue(SuperbWarfareExplosionProtection.supportedVersion("0.8.9.2-hotfix"));
        assertFalse(SuperbWarfareExplosionProtection.supportedVersion("0.8.9.1"));
        assertFalse(SuperbWarfareExplosionProtection.supportedVersion("0.8.9.3"));
        assertFalse(SuperbWarfareExplosionProtection.supportedVersion("0.9.0"));
        assertFalse(SuperbWarfareExplosionProtection.supportedVersion(""));
        assertFalse(SuperbWarfareExplosionProtection.supportedVersion(null));
    }
}
