package com.yuu18id.mangatranslator.data.ml.detection

import android.graphics.Bitmap
import com.yuu18id.mangatranslator.data.ml.TextDetector
import com.yuu18id.mangatranslator.domain.model.DetectorConfig
import com.yuu18id.mangatranslator.domain.model.DetectorType
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runtime dispatcher selecting between bundled text detectors based on [DetectorConfig.detectorType].
 */
@Singleton
class RoutingTextDetector @Inject constructor(
    private val ctdDetector: CtdDetector,
    private val ogkaluDetector: OgkaluDetector
) : TextDetector {

    override suspend fun detect(
        bitmap: Bitmap,
        config: DetectorConfig
    ): TextDetector.DetectionResult {
        return when (config.detectorType) {
            DetectorType.CTD -> ctdDetector.detect(bitmap, config)
            DetectorType.OGKALU -> ogkaluDetector.detect(bitmap, config)
        }
    }
}
