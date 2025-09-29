package com.example.yoporth

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.support.common.FileUtil
import org.tensorflow.lite.support.common.ops.CastOp
import org.tensorflow.lite.support.common.ops.NormalizeOp
import org.tensorflow.lite.support.image.ImageProcessor
import org.tensorflow.lite.support.image.TensorImage
import org.tensorflow.lite.support.tensorbuffer.TensorBuffer
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.BlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue

class Detector(
    private val context: Context,
    private val modelPath: String,
    private val labelPath: String,
    private val detectorListener: DetectorListener
) {

    public var interpreter: Interpreter? = null
    private var labels = mutableListOf<String>()

    private var tensorWidth = 0
    private var tensorHeight = 0
    private var numChannel = 0
    private var numElements = 0

    private val imageProcessor = ImageProcessor.Builder()
        .add(NormalizeOp(INPUT_MEAN, INPUT_STANDARD_DEVIATION))
        .add(CastOp(INPUT_IMAGE_TYPE))
        .build()

    // Thread pool for the background work.
    private val executor = Executors.newSingleThreadExecutor()
    // A thread-safe queue for the bitmaps to be processed.
    private val processingQueue: BlockingQueue<Bitmap> = LinkedBlockingQueue()
    // Handler to post results back to the main UI thread.
    private val mainHandler = Handler(Looper.getMainLooper())

    fun setup() {
        executor.execute {
            try {
                val model = FileUtil.loadMappedFile(context, modelPath)
                val options = Interpreter.Options()
                options.numThreads = 4
                interpreter = Interpreter(model, options)

                val inputShape = interpreter?.getInputTensor(0)?.shape() ?: return@execute
                val outputShape = interpreter?.getOutputTensor(0)?.shape() ?: return@execute

                tensorWidth = inputShape[1]
                tensorHeight = inputShape[2]
                numChannel = outputShape[1]
                numElements = outputShape[2]

                loadLabels()

                // Start the processing loop after setup is complete.
                startProcessingLoop()

            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun loadLabels() {
        try {
            val inputStream: InputStream = context.assets.open(labelPath)
            val reader = BufferedReader(InputStreamReader(inputStream))

            var line: String? = reader.readLine()
            while (line != null && line != "") {
                labels.add(line)
                line = reader.readLine()
            }

            reader.close()
            inputStream.close()
        } catch (e: IOException) {
            e.printStackTrace()
        }
    }

    // In Detector.kt

    private fun startProcessingLoop() {
        executor.execute {
            // The while loop condition is crucial for a clean exit
            while (!Thread.currentThread().isInterrupted) {
                try {
                    // Waits for an image, and if interrupted, throws InterruptedException
                    val frame = processingQueue.take()
                    // DetectAsync uses this private loop
                    detect(frame)
                } catch (e: InterruptedException) {
                    // When interrupted, set the flag and break the loop
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
    }


    // New method to submit a Bitmap to the processing queue
    fun detectAsync(frame: Bitmap) {
        // Clear old frames if the queue is getting too big to prevent lag.
        if (processingQueue.size >= 1) {
            processingQueue.clear()
        }
        processingQueue.offer(frame)
    }

    fun detect(frame: Bitmap) {
        interpreter ?: return
        if (tensorWidth == 0 || tensorHeight == 0 || numChannel == 0 || numElements == 0) return

        val inferenceTime = SystemClock.uptimeMillis()
        val resizedBitmap = Bitmap.createScaledBitmap(frame, tensorWidth, tensorHeight, false)
        val tensorImage = TensorImage(DataType.FLOAT32)
        tensorImage.load(resizedBitmap)
        val processedImage = imageProcessor.process(tensorImage)
        val imageBuffer = processedImage.buffer
        val output = TensorBuffer.createFixedSize(intArrayOf(1, numChannel, numElements), OUTPUT_IMAGE_TYPE)
        interpreter?.run(imageBuffer, output.buffer)

        val bestBoxes = bestBox(output.floatArray)
        val finalInferenceTime = SystemClock.uptimeMillis() - inferenceTime

        // Post the result to the main thread
        mainHandler.post {
            if (bestBoxes == null) {
                detectorListener.onEmptyDetect()
            } else {
                detectorListener.onDetect(bestBoxes, finalInferenceTime)
            }
        }
    }

    // In Detector.kt

    fun clear() {
        // 1. Signal the processing loop to stop by interrupting the thread.
        //    The startProcessingLoop is running inside this executor,
        //    so shutting down the executor will interrupt the thread.
        //    We use shutdown() and awaitTermination for a graceful stop.
        // executor.shutdownNow() // <-- Old, problematic line

        // Graceful shutdown:
        processingQueue.clear() // Remove any pending frames
        executor.shutdown() // Initiates a graceful shutdown

        // Wait for the thread to terminate (optional but safer for native resources)
        try {
            if (!executor.awaitTermination(300, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                // If it takes too long, force shutdown.
                executor.shutdownNow()
            }
        } catch (e: InterruptedException) {
            executor.shutdownNow()
            Thread.currentThread().interrupt()
        }

        // 2. Only close the interpreter AFTER the threads have been shut down.
        interpreter?.close()
        interpreter = null
    }

    private fun bestBox(array: FloatArray) : List<BoundingBox>? {

        val boundingBoxes = mutableListOf<BoundingBox>()

        for (c in 0 until numElements) {
            var maxConf = -1.0f
            var maxIdx = -1
            var j = 4
            var arrayIdx = c + numElements * j
            while (j < numChannel){
                if (array[arrayIdx] > maxConf) {
                    maxConf = array[arrayIdx]
                    maxIdx = j - 4
                }
                j++
                arrayIdx += numElements
            }

            if (maxConf > CONFIDENCE_THRESHOLD) {
                val clsName = labels[maxIdx]
                val cx = array[c] // 0
                val cy = array[c + numElements] // 1
                val w = array[c + numElements * 2]
                val h = array[c + numElements * 3]
                val x1 = cx - (w/2F)
                val y1 = cy - (h/2F)
                val x2 = cx + (w/2F)
                val y2 = cy + (h/2F)
                if (x1 < 0F || x1 > 1F) continue
                if (y1 < 0F || y1 > 1F) continue
                if (x2 < 0F || x2 > 1F) continue
                if (y2 < 0F || y2 > 1F) continue

                boundingBoxes.add(
                    BoundingBox(
                        x1 = x1, y1 = y1, x2 = x2, y2 = y2,
                        cx = cx, cy = cy, w = w, h = h,
                        cnf = maxConf, cls = maxIdx, clsName = clsName
                    )
                )
            }
        }

        if (boundingBoxes.isEmpty()) return null

        return applyNMS(boundingBoxes)
    }

    private fun applyNMS(boxes: List<BoundingBox>) : MutableList<BoundingBox> {
        val sortedBoxes = boxes.sortedByDescending { it.cnf }.toMutableList()
        val selectedBoxes = mutableListOf<BoundingBox>()

        while(sortedBoxes.isNotEmpty()) {
            val first = sortedBoxes.first()
            selectedBoxes.add(first)
            sortedBoxes.remove(first)

            val iterator = sortedBoxes.iterator()
            while (iterator.hasNext()) {
                val nextBox = iterator.next()
                val iou = calculateIoU(first, nextBox)
                if (iou >= IOU_THRESHOLD) {
                    iterator.remove()
                }
            }
        }

        return selectedBoxes
    }

    private fun calculateIoU(box1: BoundingBox, box2: BoundingBox): Float {
        val x1 = maxOf(box1.x1, box2.x1)
        val y1 = maxOf(box1.y1, box2.y1)
        val x2 = minOf(box1.x2, box2.x2)
        val y2 = minOf(box1.y2, box2.y2)
        val intersectionArea = maxOf(0F, x2 - x1) * maxOf(0F, y2 - y1)
        val box1Area = box1.w * box1.h
        val box2Area = box2.w * box2.h
        return intersectionArea / (box1Area + box2Area - intersectionArea)
    }

    interface DetectorListener {
        fun onEmptyDetect()
        fun onDetect(boundingBoxes: List<BoundingBox>, inferenceTime: Long)
    }

    companion object {
        private const val INPUT_MEAN = 0f
        private const val INPUT_STANDARD_DEVIATION = 255f
        private val INPUT_IMAGE_TYPE = DataType.FLOAT32
        private val OUTPUT_IMAGE_TYPE = DataType.FLOAT32
        private const val CONFIDENCE_THRESHOLD = 0.3F
        private const val IOU_THRESHOLD = 0.5F
    }
}