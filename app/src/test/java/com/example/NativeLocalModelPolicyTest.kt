package com.example

import com.example.core.ai.LocalModelPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeLocalModelPolicyTest {
    private val gb = 1024L * 1024L * 1024L
    private val mb = 1024L * 1024L

    @Test fun admitsSmallModelWhenFourGbDeviceHasHeadroom() {
        assertTrue(LocalModelPolicy.canLoad(4 * gb, 1200 * mb, 500 * mb))
    }

    @Test fun rejectsDevicesBelowThreeGbTotalRam() {
        assertFalse(LocalModelPolicy.canLoad(2 * gb, 1500 * mb, 300 * mb))
    }

    @Test fun rejectsModelWhenAvailableRamIsInsufficient() {
        assertFalse(LocalModelPolicy.canLoad(4 * gb, 600 * mb, 500 * mb))
    }

    @Test fun rejectsModelsAboveTwoGbSafetyLimit() {
        assertFalse(LocalModelPolicy.canLoad(8 * gb, 7 * gb, 3 * gb))
    }
}
