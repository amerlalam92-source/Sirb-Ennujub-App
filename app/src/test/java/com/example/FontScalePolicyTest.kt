package com.example

import com.example.presentation.common.FontScalePolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class FontScalePolicyTest {

    @Test
    fun `clamp bounds system fontScale to 1_0f through 1_3f`() {
        assertEquals(1.0f, FontScalePolicy.clamp(0.8f), 0.0001f)
        assertEquals(1.0f, FontScalePolicy.clamp(1.0f), 0.0001f)
        assertEquals(1.15f, FontScalePolicy.clamp(1.15f), 0.0001f)
        assertEquals(1.3f, FontScalePolicy.clamp(1.3f), 0.0001f)
        assertEquals(1.3f, FontScalePolicy.clamp(2.0f), 0.0001f)
        assertEquals(1.0f, FontScalePolicy.clamp(Float.NaN), 0.0001f)
    }
}
