package com.yuu18id.mangatranslator.data.ml.detection

import ai.onnxruntime.OnnxTensor
import android.graphics.Bitmap
import com.yuu18id.mangatranslator.data.ml.OnnxModelManager
import com.yuu18id.mangatranslator.data.ml.TextDetector
import com.yuu18id.mangatranslator.domain.model.DetectorConfig
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.nio.FloatBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

@Singleton
class CtdDetector @Inject constructor(
    private val modelManager: OnnxModelManager
) : TextDetector {

    companion object {
        private const val TARGET_SIZE = 1024
    }

    override suspend fun detect(
        image: Bitmap,
        config: DetectorConfig
    ): TextDetector.DetectionResult = withContext(Dispatchers.Default) {
        val session = modelManager.createSession(OnnxModelManager.ModelType.CTD_DETECTOR, useNnapi = false)
        val env = modelManager.ortEnvironment

        val originalW = image.width
        val originalH = image.height

        val inputTensorInfo = session.inputInfo.values.firstOrNull()?.info as? ai.onnxruntime.TensorInfo
        val shape = inputTensorInfo?.shape
        val modelTargetH = shape?.getOrNull(2)?.takeIf { it > 0 }?.toInt() ?: TARGET_SIZE
        val targetSize = modelTargetH
        val scale = min(targetSize.toFloat() / originalW.coerceAtLeast(1), targetSize.toFloat() / originalH.coerceAtLeast(1))
        val newW = (originalW * scale).toInt().coerceIn(1, targetSize)
        val newH = (originalH * scale).toInt().coerceIn(1, targetSize)

        var mat: Mat? = null
        var resizedMat: Mat? = null
        var paddedMat: Mat? = null
        var maskMat: Mat? = null
        var linesMat: Mat? = null
        var maskCropped: Mat? = null
        var linesCropped: Mat? = null
        val maskCropped8u = Mat()
        val linesResized = Mat()
        var binaryLines: Mat? = null
        val hierarchy = Mat()
        val mask8u = Mat()
        var inputTensor: OnnxTensor? = null
        var result: ai.onnxruntime.OrtSession.Result? = null

        try {
            mat = Mat()
            Utils.bitmapToMat(image, mat)
            Imgproc.cvtColor(mat, mat, Imgproc.COLOR_RGBA2RGB)

            resizedMat = Mat()
            Imgproc.resize(mat, resizedMat, Size(newW.toDouble(), newH.toDouble()))

            val dw = targetSize - newW
            val dh = targetSize - newH
            paddedMat = Mat()
            Core.copyMakeBorder(resizedMat, paddedMat, 0, dh, 0, dw, Core.BORDER_CONSTANT, org.opencv.core.Scalar(127.5, 127.5, 127.5))

            val byteBuffer = java.nio.ByteBuffer.allocateDirect(3 * targetSize * targetSize * 4)
                .order(java.nio.ByteOrder.nativeOrder())
            val floatBuffer = byteBuffer.asFloatBuffer()

            val planeSize = targetSize * targetSize
            val bytes = ByteArray(planeSize * 3)
            paddedMat.get(0, 0, bytes)

            // Bulk-fill planar NCHW FloatArray in Kotlin and push once to direct FloatBuffer
            val planarFloats = FloatArray(3 * planeSize)
            val planeG = planeSize
            val planeB = 2 * planeSize
            val inv255 = 1.0f / 255.0f
            for (pixelIdx in 0 until planeSize) {
                val baseIdx = pixelIdx * 3
                planarFloats[pixelIdx] = (bytes[baseIdx].toInt() and 0xFF) * inv255
                planarFloats[planeG + pixelIdx] = (bytes[baseIdx + 1].toInt() and 0xFF) * inv255
                planarFloats[planeB + pixelIdx] = (bytes[baseIdx + 2].toInt() and 0xFF) * inv255
            }
            floatBuffer.put(planarFloats)
            floatBuffer.position(0)

            maskMat = Mat(targetSize, targetSize, CvType.CV_32FC1)
            linesMat = Mat(targetSize, targetSize, CvType.CV_32FC1)
            inputTensor = OnnxTensor.createTensor(
                env,
                floatBuffer,
                longArrayOf(1, 3, targetSize.toLong(), targetSize.toLong())
            )

            val inputName = session.inputNames.iterator().next()
            result = session.run(mapOf(inputName to inputTensor))

            // Outputs: [0] blk [1, 64512, 7], [1] seg (mask [1, 1, 1024, 1024]), [2] det (lines [1, 2, 1024, 1024])
            val maskOnnxTensor = result.get(1) as OnnxTensor
            val linesOnnxTensor = result.get(2) as OnnxTensor

            val maskFlat = FloatArray(targetSize * targetSize)
            val linesFlat = FloatArray(targetSize * targetSize)

            maskOnnxTensor.floatBuffer.get(maskFlat)
            // det has 2 channels; channel 0 contains the textline probability heatmap
            linesOnnxTensor.floatBuffer.get(linesFlat)

            maskMat.put(0, 0, maskFlat)
            linesMat.put(0, 0, linesFlat)

            // Unpad from bottom/right: submat(0, newH, 0, newW)
            maskCropped = maskMat.submat(0, newH, 0, newW)
            linesCropped = linesMat.submat(0, newH, 0, newW)

            // Convert mask to 8-bit before upscaling to save 75% memory on high-resolution scans
            maskCropped.convertTo(maskCropped8u, CvType.CV_8UC1, 255.0)
            Imgproc.resize(maskCropped8u, mask8u, Size(originalW.toDouble(), originalH.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
            Imgproc.resize(linesCropped, linesResized, Size(originalW.toDouble(), originalH.toDouble()))

            // Binarize using textThreshold, then evaluate contours with boxThreshold
            binaryLines = DetectionPostProcessor.binarize(linesResized, config.textThreshold)
            val contours = ArrayList<org.opencv.core.MatOfPoint>()
            Imgproc.findContours(binaryLines, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)

            val textlines = mutableListOf<Pair<List<Point>, Float>>()
            for (contour in contours) {
                if (contour.rows() < 4) {
                    contour.release()
                    continue
                }
                val (box, shortSide) = DetectionPostProcessor.getMiniBoxes(contour)
                if (shortSide < 3) {
                    contour.release()
                    continue
                }
                
                // Score against the actual text contour strokes (matching Python CTD SegDetectorRepresenter)
                val contourPoints = contour.toList()
                val score = DetectionPostProcessor.boxScoreFast(linesResized, contourPoints)
                if (score < config.boxThreshold) {
                    contour.release()
                    continue
                }
                
                val unclippedBox = DetectionPostProcessor.unclipContour(contour, config.unclipRatio)
                textlines.add(Pair(unclippedBox, score))
                contour.release()
            }

            val nmsBoxes = DetectionPostProcessor.nonMaxSuppression(textlines, 0.3f)
            val quadrilaterals = nmsBoxes.map { (pts, score) ->
                val clampedPts = DetectionPostProcessor.expandQuadrilateral(
                    points = pts,
                    imageWidth = originalW,
                    imageHeight = originalH
                )
                val pointFs = clampedPts.map { android.graphics.PointF(it.x.toFloat(), it.y.toFloat()) }
                Quadrilateral.fromPoints(pointFs, text = "", prob = score)
            }

            // Convert mask to 8-bit bitmap [0, 255]
            val maskBitmap = Bitmap.createBitmap(originalW, originalH, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(mask8u, maskBitmap)

            return@withContext TextDetector.DetectionResult(
                textlines = quadrilaterals,
                mask = maskBitmap
            )
        } finally {
            inputTensor?.close()
            result?.close()
            mat?.release()
            resizedMat?.release()
            paddedMat?.release()
            maskMat?.release()
            linesMat?.release()
            maskCropped?.release()
            linesCropped?.release()
            maskCropped8u.release()
            linesResized.release()
            binaryLines?.release()
            hierarchy.release()
            mask8u.release()
        }
    }
}
