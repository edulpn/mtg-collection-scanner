package dev.edulpn.cardscanner.platform.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.common.util.concurrent.ListenableFuture
import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.recognition.image.PixelImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/**
 * The back camera through CameraX (spec §4.1): a preview for the viewfinder and full-resolution stills for
 * recognition. [CameraViewfinder] opens it with [open] while it is on screen and closes it when it leaves, so the
 * camera follows the screen's lifecycle and is released when the app goes to the background.
 *
 * Call [open], [close] and [zoomBy] from the main thread, as CameraX requires.
 */
class CameraXCamera(
    private val context: Context,
    /** Where pictures are turned upright, cut and scaled. */
    private val compute: CoroutineDispatcher,
) : CameraSource {
    private val _status = MutableStateFlow<CameraStatus>(CameraStatus.Starting)
    override val status: StateFlow<CameraStatus> = _status.asStateFlow()

    private val _surfaceRequest = MutableStateFlow<SurfaceRequest?>(null)

    /** What the viewfinder draws the preview into. */
    val surfaceRequest: StateFlow<SurfaceRequest?> = _surfaceRequest.asStateFlow()

    private val ownership = CameraOwnership<LifecycleOwner>()
    internal val opening = ownership.opening

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null

    /** Kept while the app runs, so the zoom the user pinched to is still there when the camera opens again. */
    private var zoom = INITIAL_ZOOM

    /** Opens the camera for as long as [owner] is started. Never throws: a camera that can't open shows in [status]. */
    suspend fun open(owner: LifecycleOwner) {
        val attempt = ownership.begin(owner)
        // The last owner's request was answered already; the new owner's viewfinder waits for its own.
        _surfaceRequest.value = null
        _status.value = CameraStatus.Starting
        try {
            val provider = ProcessCameraProvider.awaitInstance(context)
            if (!ownership.isCurrent(attempt)) return
            this.provider = provider
            // Both use cases are 4:3, so the guide drawn over the preview is the same part of the still.
            val fourByThree = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            val preview = Preview.Builder().setResolutionSelector(fourByThree.build()).build()
            preview.setSurfaceProvider { request ->
                if (ownership.isCurrent(attempt)) {
                    _surfaceRequest.value = request
                } else {
                    request.willNotProvideSurface()
                }
            }
            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(fourByThree.setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY).build())
                .build()
            provider.unbindAll()
            val bound = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
            bound.cameraControl.setZoomRatio(clampedZoom(bound, zoom))
            camera = bound
            imageCapture = capture
            _status.value = CameraStatus.Ready
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (ownership.isCurrent(attempt)) {
                _status.value = CameraStatus.Unavailable("The camera couldn't be opened. Close other apps that use it and come back.")
            }
        }
    }

    /**
     * Closes the camera if [owner] is the one it was last opened for. A scan screen that is still fading out when the
     * next one opens closes after that one opened, and must not take the camera away from it.
     */
    fun close(owner: LifecycleOwner) {
        if (!ownership.end(owner)) return
        provider?.unbindAll()
        camera = null
        imageCapture = null
        _surfaceRequest.value = null
        _status.value = CameraStatus.Starting
    }

    override fun zoomBy(factor: Double) {
        val camera = camera ?: return
        zoom = clampedZoom(camera, zoom * factor.toFloat())
        camera.cameraControl.setZoomRatio(zoom)
    }

    override suspend fun capture(area: FrameArea, longSide: Int): PixelImage {
        val camera = camera ?: throw CameraFailure("The camera isn't ready yet.")
        val imageCapture = imageCapture ?: throw CameraFailure("The camera isn't ready yet.")
        focusOn(camera, area)
        val proxy = try {
            takePicture(imageCapture)
        } catch (e: ImageCaptureException) {
            throw CameraFailure("The camera couldn't take the picture. Try again.", e)
        }
        // Closed here and not inside the block: a cancellation between the picture and the cut never enters it.
        return try {
            withContext(compute) { cut(proxy, area, longSide) }
        } finally {
            proxy.close()
        }
    }

    /**
     * One autofocus on the middle of [area] before the picture (spec §5.4): the distance to the top card changes as
     * the pile grows. A focus that fails or times out doesn't stop the capture; the picture is taken as it is.
     */
    private suspend fun focusOn(camera: Camera, area: FrameArea) {
        // The factory works in the sensor's own orientation: turned a quarter from the upright picture.
        val rotation = camera.cameraInfo.sensorRotationDegrees
        val x = ((area.left + area.right) / 2).toFloat()
        val y = ((area.top + area.bottom) / 2).toFloat()
        val (sensorX, sensorY) = when (rotation) {
            90 -> y to 1f - x
            180 -> 1f - x to 1f - y
            270 -> 1f - y to x
            else -> x to y
        }
        val point = SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(sensorX, sensorY, FOCUS_AREA_SIZE)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(FOCUS_HOLD_SECONDS, TimeUnit.SECONDS)
            .build()
        try {
            camera.cameraControl.startFocusAndMetering(action).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Out of focus range, or the camera is closing: the capture decides what happens next.
        }
    }

    private suspend fun takePicture(capture: ImageCapture): ImageProxy = suspendCancellableCoroutine { continuation ->
        capture.takePicture(
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    // Resumed after a cancellation, the picture would never be closed and the camera would stall.
                    continuation.resume(image) { _, proxy, _ -> proxy.close() }
                }

                override fun onError(exception: ImageCaptureException) = continuation.resumeWithException(exception)
            },
        )
    }

    /** The part of the picture inside [area], upright, with its longer side at most [longSide] pixels. */
    private fun cut(proxy: ImageProxy, area: FrameArea, longSide: Int): PixelImage {
        val sensor = proxy.toBitmap()
        val turn = Matrix().apply { postRotate(proxy.imageInfo.rotationDegrees.toFloat()) }
        val upright = if (proxy.imageInfo.rotationDegrees == 0) sensor else Bitmap.createBitmap(sensor, 0, 0, sensor.width, sensor.height, turn, true)
        val left = (area.left * upright.width).roundToInt().coerceIn(0, upright.width - 1)
        val top = (area.top * upright.height).roundToInt().coerceIn(0, upright.height - 1)
        val width = ((area.right - area.left) * upright.width).roundToInt().coerceIn(1, upright.width - left)
        val height = ((area.bottom - area.top) * upright.height).roundToInt().coerceIn(1, upright.height - top)
        val card = Bitmap.createBitmap(upright, left, top, width, height)
        val scale = longSide.toFloat() / maxOf(width, height)
        val sized = if (scale >= 1f) card else Bitmap.createScaledBitmap(card, (width * scale).roundToInt(), (height * scale).roundToInt(), true)
        val pixels = IntArray(sized.width * sized.height)
        sized.getPixels(pixels, 0, sized.width, 0, 0, sized.width, sized.height)
        return PixelImage(sized.width, sized.height, pixels)
    }

    private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addListener(
            {
                try {
                    continuation.resume(get())
                } catch (e: Exception) {
                    continuation.resumeWithException(e.cause ?: e)
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private fun clampedZoom(camera: Camera, ratio: Float): Float {
        val zoom = camera.cameraInfo.zoomState.value
        // Below 1× the phone switches to its ultrawide lens: that is what fits the top card of a full stand in the picture.
        val min = zoom?.minZoomRatio ?: 1f
        val max = minOf(zoom?.maxZoomRatio ?: 1f, MAX_ZOOM)
        return ratio.coerceIn(min, max)
    }

    private companion object {
        /** The main lens as it is: the guide and the cut-out's size are made for it (see `CardScanner`). */
        const val INITIAL_ZOOM = 1f
        const val MAX_ZOOM = 4f
        const val FOCUS_AREA_SIZE = 0.25f
        const val FOCUS_HOLD_SECONDS = 3L
    }
}
