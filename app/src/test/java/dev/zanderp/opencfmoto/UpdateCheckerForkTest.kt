// SPDX-License-Identifier: AGPL-3.0-or-later
package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerForkTest {
    // MotoDash: releases are tagged v0.1.0, v0.1.1, … with one asset named MotoDash.apk.
    @Test
    fun motoDashSemverTags() {
        assertEquals(true, UpdateChecker.isNewerFork("v0.1.1", "0.1.0", manual = false))
        assertEquals(true, UpdateChecker.isNewerFork("v0.2.0", "0.1.9", manual = false))
        assertEquals(true, UpdateChecker.isNewerFork("v1.0.0", "0.9.0", manual = false))
        assertEquals(false, UpdateChecker.isNewerFork("v0.1.0", "0.1.0", manual = true))
        assertEquals(false, UpdateChecker.isNewerFork("v0.1.0", "0-dev.12", manual = false))
    }

    @Test
    fun motoDashApkIsPicked() {
        assertTrue(UpdateChecker.isPhoneApk("MotoDash.apk"))
        assertFalse(UpdateChecker.isPhoneApk("MotoDash-WearOS.apk"))
        assertFalse(UpdateChecker.isPhoneApk("MotoDash.apk.sha256"))
    }

    @Test
    fun newerReleaseIsOffered() {
        assertEquals(true, UpdateChecker.isNewerFork("v2", "1", manual = false))
        assertEquals(true, UpdateChecker.isNewerFork("v1.1", "1", manual = false))
    }

    @Test
    fun sameOrOlderReleaseIsNot() {
        assertEquals(false, UpdateChecker.isNewerFork("v1", "1", manual = false))
        assertEquals(false, UpdateChecker.isNewerFork("v1", "1.1", manual = true))
    }

    @Test
    fun devBuildOnlyOnManualCheck() {
        assertEquals(false, UpdateChecker.isNewerFork("v1", "1-dev", manual = false))
        assertEquals(true, UpdateChecker.isNewerFork("v1", "1-dev", manual = true))
    }

    @Test
    fun preRenameBuildsAreOffered() {
        assertEquals(true, UpdateChecker.isNewerFork("v1", "2.0.18-zontes2", manual = false))
    }

    @Test
    fun foreignTagFallsBack() {
        assertNull(UpdateChecker.isNewerFork("zontes-3", "1", manual = false))
        assertNull(UpdateChecker.isNewerFork("2.0.19-pre", "1", manual = false))
    }
}
