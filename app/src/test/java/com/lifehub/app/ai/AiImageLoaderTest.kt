package com.lifehub.app.ai

import org.junit.Assert.assertEquals
import org.junit.Test

/** 图片压缩前的采样倍率计算：始终取 2 的幂并保证最长边不超过上限。 */
class AiImageLoaderTest {

    @Test
    fun computesPowerOfTwoSampleSizeToBoundLongestEdge() {
        assertEquals(1, AiImageLoader.computeInSampleSize(1024, 1024))
        assertEquals(2, AiImageLoader.computeInSampleSize(1025, 768))
        assertEquals(4, AiImageLoader.computeInSampleSize(4000, 3000))
        assertEquals(4, AiImageLoader.computeInSampleSize(1000, 3000))
        assertEquals(1, AiImageLoader.computeInSampleSize(0, 0))
        assertEquals(4, AiImageLoader.computeInSampleSize(1024, 1024, maxEdge = 360))
    }
}
