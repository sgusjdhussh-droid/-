package app.ishara

import android.content.res.AssetManager
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.channels.FileChannel

/** One camera thread owns both interpreters and all their reusable tensors. */
internal class HandTracker(
    assets: AssetManager,
    /** TensorFlow Lite CPU threads: more can shorten inference on big-core phones, too many can throttle. */
    threads: Int = DEFAULT_THREADS
) : AutoCloseable {
    companion object {
        /** Conservative on purpose: the 4-thread variant aborted the native interpreter on some phones. */
        const val DEFAULT_THREADS = 2
    }
    private class Model(assets: AssetManager, filename: String, private val size: Int, private val threads: Int) : AutoCloseable {
        private val model = assets.openFd(filename).use { fd ->
            FileInputStream(fd.fileDescriptor).use { stream ->
                stream.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        }
        private val net = Interpreter(model, Interpreter.Options().setNumThreads(threads))
        private val rgb = FloatArray(size * size * 3)
        private val input = ByteBuffer.allocateDirect(rgb.size * 4).order(ByteOrder.nativeOrder())
        private val inputs = arrayOf<Any>(input)
        private val outputs = (0 until net.outputTensorCount).associateWith { index ->
            ByteBuffer.allocateDirect(net.getOutputTensor(index).numBytes()).order(ByteOrder.nativeOrder())
        }
        private val results = outputs.values.map { it.asFloatBuffer() }

        fun run(frame: SelfieFrame, crop: Crop): List<FloatBuffer> {
            frame.fill(crop, size, rgb)
            input.asFloatBuffer().put(rgb)
            for (out in outputs.values) out.rewind()
            net.runForMultipleInputsOutputs(inputs, outputs)
            return results
        }

        override fun close() = net.close()
    }

    private val detector = Model(assets, "hand_detector.tflite", HandVision.PALM_SIZE, threads)
    private val landmarks = try {
        Model(assets, "hand_landmarks_detector.tflite", HandVision.HAND_SIZE, threads)
    } catch (e: Exception) {
        detector.close()
        throw e
    }

    fun detect(frame: SelfieFrame): List<Hand> {
        val image = Crop(frame.width / 2.0, frame.height / 2.0, maxOf(frame.width, frame.height).toDouble())
        val outputs = detector.run(frame, image)
        return HandVision.crops(image, outputs[0], outputs[1]).mapNotNull { crop ->
            HandVision.hand(crop, landmarks.run(frame, crop))
        }
    }

    override fun close() {
        landmarks.close()
        detector.close()
    }
}
