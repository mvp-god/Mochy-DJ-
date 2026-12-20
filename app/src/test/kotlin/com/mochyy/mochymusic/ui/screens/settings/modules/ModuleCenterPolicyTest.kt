package com.mochyy.mochymusic.ui.screens.settings.modules

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleCenterPolicyTest {
    @Test fun blankQueryIncludesEveryStatus() {
        assertTrue(ModuleCenterPolicy.matches("Look", true, "  ", null))
        assertTrue(ModuleCenterPolicy.matches("Provider", false, "", null))
    }

    @Test fun searchTrimsInputAndIgnoresCase() {
        assertTrue(ModuleCenterPolicy.matches("Signature Look", true, " signature ", null))
        assertFalse(ModuleCenterPolicy.matches("Lyrics", true, "signature", null))
    }

    @Test fun statusAndNameFiltersCombine() {
        assertTrue(ModuleCenterPolicy.matches("Local Source", false, "local", false))
        assertFalse(ModuleCenterPolicy.matches("Local Source", true, "local", false))
        assertFalse(ModuleCenterPolicy.matches("Other Source", false, "local", false))
        assertTrue(ModuleCenterPolicy.matches("Local Source", true, "", true))
    }

    @Test fun reorderRequiresTheUsersUnfilteredOrder() {
        assertTrue(ModuleCenterPolicy.canReorder(true, false, "  ", null))
        assertFalse(ModuleCenterPolicy.canReorder(false, false, "", null))
    }

    @Test fun filteredReorderCannotChangeHiddenModules() {
        assertFalse(ModuleCenterPolicy.canReorder(true, true, "", null))
        assertFalse(ModuleCenterPolicy.canReorder(true, false, "Look", null))
        assertFalse(ModuleCenterPolicy.canReorder(true, false, "", true))
        assertFalse(ModuleCenterPolicy.canReorder(true, false, "", false))
    }
}
