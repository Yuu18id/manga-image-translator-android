package com.yuu18id.mangatranslator.data.ml.inpainting

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import com.yuu18id.mangatranslator.data.ml.Inpainter
import com.yuu18id.mangatranslator.data.ml.OnnxModelManager
import com.yuu18id.mangatranslator.domain.model.InpaintConfig
import java.nio.FloatBuffer
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AotInpainter @Inject constructor(
    private val onnxModelManager: OnnxModelManager
) : Inpainter {

    companion object {
        private const val MASK_PIXEL_THRESHOLD = 16

        /**
         * Treats anti-aliased bilinear-downscaled mask pixels (>= 16) as masked so subtle
         * glyph edges are erased instead of leaving halftone outlines after inpainting.
         */
        internal fun isMaskedInputPixel(pixel: Int): Boolean = (pixel and 0xFF) >= MASK_PIXEL_THRESHOLD
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun inpaint(image: Bitmap, mask: Bitmap, config: InpaintConfig): Bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val env = onnxModelManager.ortEnvironment
        val session = onnxModelManager.createSession(OnnxModelManager.ModelType.AOT_INPAINTER, useNnapi = false)

        val inputTensorInfo = session.inputInfo.values.firstOrNull()?.info as? ai.onnxruntime.TensorInfo
        val shape = inputTensorInfo?.shape
        val modelTargetH = shape?.getOrNull(2)?.takeIf { it > 0 }?.toInt() ?: 512
        val targetSize = if (modelTargetH > 0) modelTargetH else 512
        val targetH = targetSize
        val targetW = targetSize

        val origW = image.width
        val origH = image.height

        // Calculate aspect-ratio preserving dimensions (letterbox) to avoid squishing
        val scale = minOf(targetW.toFloat() / origW, targetH.toFloat() / origH)
        val scaledW = (origW * scale).toInt().coerceIn(1, targetW)
        val scaledH = (origH * scale).toInt().coerceIn(1, targetH)

        val scaledImage = Bitmap.createScaledBitmap(image, scaledW, scaledH, true)
        val scaledMask = Bitmap.createScaledBitmap(mask, scaledW, scaledH, true)

        val paddedImage = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val paddedMask = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)

        val canvasImage = Canvas(paddedImage)
        // Replicate edge pixels across any letterbox margins via CLAMP shader instead of black
        // zero-padding so AOT convolutions near bottom/right edges don't bleed dark borders.
        val clampPaint = Paint().apply {
            shader = BitmapShader(scaledImage, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        canvasImage.drawRect(0f, 0f, targetW.toFloat(), targetH.toFloat(), clampPaint)

        val canvasMask = Canvas(paddedMask)
        canvasMask.drawBitmap(scaledMask, 0f, 0f, null)

        var inputTensor: OnnxTensor? = null
        var result: ai.onnxruntime.OrtSession.Result? = null
        var inpaintedCropped: Bitmap? = null
        var inpaintedOriginalSize: Bitmap? = null

        try {
            inputTensor = prepareInputTensor(paddedImage, paddedMask, env)
            val inputName = session.inputNames.iterator().next()
            result = session.run(mapOf(inputName to inputTensor))

            val outputTensor = result.get(0) as OnnxTensor
            val floatBuffer = outputTensor.floatBuffer
            val outputFloatArray = FloatArray(floatBuffer.remaining())
            floatBuffer.get(outputFloatArray)

            val inpaintedResized = denormalizeOutput(outputFloatArray, targetW, targetH)

            // Crop the valid scaled region, eliminating letterbox padding
            inpaintedCropped = Bitmap.createBitmap(inpaintedResized, 0, 0, scaledW, scaledH)
            if (inpaintedResized != inpaintedCropped) inpaintedResized.recycle()

            inpaintedOriginalSize = Bitmap.createScaledBitmap(inpaintedCropped, origW, origH, true)
            val finalResult = blendBitmaps(image, inpaintedOriginalSize, mask)

            return@withContext finalResult
        } finally {
            if (scaledImage != image) scaledImage.recycle()
            if (scaledMask != mask) scaledMask.recycle()
            paddedImage.recycle()
            paddedMask.recycle()
            inpaintedCropped?.recycle()
            inpaintedOriginalSize?.recycle()
            inputTensor?.close()
            result?.close()
        }
    }

    private fun prepareInputTensor(image: Bitmap, mask: Bitmap, env: OrtEnvironment): OnnxTensor {
        val w = image.width
        val h = image.height
        val totalPixels = w * h
        val byteBuffer = java.nio.ByteBuffer.allocateDirect(1 * 4 * h * w * 4)
            .order(java.nio.ByteOrder.nativeOrder())
        val floatBuffer = byteBuffer.asFloatBuffer()

        val imagePixels = IntArray(totalPixels)
        image.getPixels(imagePixels, 0, w, 0, 0, w, h)
        
        val maskPixels = IntArray(totalPixels)
        mask.getPixels(maskPixels, 0, w, 0, 0, w, h)

        val inv127 = 1.0f / 127.5f
        val tensorData = FloatArray(4 * totalPixels)
        val planeR = totalPixels
        val planeG = 2 * totalPixels
        val planeB = 3 * totalPixels

        // Single pass filling Channel 0 (Mask) + Channels 1..3 (Normalized RGB * (1 - Mask))
        for (i in 0 until totalPixels) {
            if (isMaskedInputPixel(maskPixels[i])) {
                tensorData[i] = 1.0f
                tensorData[planeR + i] = 0.0f
                tensorData[planeG + i] = 0.0f
                tensorData[planeB + i] = 0.0f
            } else {
                val pixel = imagePixels[i]
                tensorData[i] = 0.0f
                tensorData[planeR + i] = (((pixel shr 16) and 0xFF) * inv127) - 1.0f
                tensorData[planeG + i] = (((pixel shr 8) and 0xFF) * inv127) - 1.0f
                tensorData[planeB + i] = ((pixel and 0xFF) * inv127) - 1.0f
            }
        }

        floatBuffer.put(tensorData)
        floatBuffer.position(0)
        return OnnxTensor.createTensor(env, floatBuffer, longArrayOf(1, 4, h.toLong(), w.toLong()))
    }

    private fun denormalizeOutput(floatArray: FloatArray, w: Int, h: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val totalPixels = w * h
        val pixels = IntArray(totalPixels)
        
        val planeG = totalPixels
        val planeB = 2 * totalPixels
        for (i in 0 until totalPixels) {
            val r = ((floatArray[i] + 1.0f) * 127.5f).toInt().coerceIn(0, 255)
            val g = ((floatArray[planeG + i] + 1.0f) * 127.5f).toInt().coerceIn(0, 255)
            val b = ((floatArray[planeB + i] + 1.0f) * 127.5f).toInt().coerceIn(0, 255)
            
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        return bitmap
    }

    private fun blendBitmaps(original: Bitmap, inpainted: Bitmap, mask: Bitmap): Bitmap {
        val origMat = org.opencv.core.Mat()
        val inpaintMat = org.opencv.core.Mat()
        val maskMat = org.opencv.core.Mat()
        val maskGray = org.opencv.core.Mat()
        val resultMat = org.opencv.core.Mat()

        try {
            org.opencv.android.Utils.bitmapToMat(original, origMat)
            org.opencv.android.Utils.bitmapToMat(inpainted, inpaintMat)
            org.opencv.android.Utils.bitmapToMat(mask, maskMat)

            if (maskMat.channels() > 1) {
                org.opencv.imgproc.Imgproc.cvtColor(maskMat, maskGray, org.opencv.imgproc.Imgproc.COLOR_RGBA2GRAY)
            } else {
                maskMat.copyTo(maskGray)
            }

            origMat.copyTo(resultMat)
            inpaintMat.copyTo(resultMat, maskGray)

            val result = Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888)
            org.opencv.android.Utils.matToBitmap(resultMat, result)
            return result
        } finally {
            origMat.release()
            inpaintMat.release()
            maskMat.release()
            maskGray.release()
            resultMat.release()
        }
    }
}
