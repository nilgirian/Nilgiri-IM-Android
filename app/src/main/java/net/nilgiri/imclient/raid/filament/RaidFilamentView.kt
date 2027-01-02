package net.nilgiri.imclient.raid.filament

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.SurfaceView
import android.widget.FrameLayout
import net.nilgiri.imclient.raid.RaidSession
import net.nilgiri.imclient.raid.RaidUiState

@SuppressLint("ViewConstructor")
class RaidFilamentView(
    context: Context,
    private val session: RaidSession,
) : FrameLayout(context) {
    private val surface = SurfaceView(context)
    private val renderer: RaidFilamentRenderer
    private var lastTwoX = 0f
    private var lastTwoY = 0f
    private var twoFinger = false
    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                session.setZoom(session.zoom * detector.scaleFactor)
                return true
            }
        },
    )

    init {
        RaidFilamentNative.ensureLoaded()
        renderer = RaidFilamentRenderer(context.applicationContext)
        addView(surface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        renderer.onTapEntity = { session.tapEntity(it) }
        renderer.localMoveProvider = { Triple(session.liveMoveX, session.liveMoveZ, session.liveFacing) }
        session.localStopPositionProvider = { renderer.localPredictedPosition }
        session.deathClipProgressProvider = { renderer.localDeathClipProgress }
        renderer.attach(surface)
        // Only handle pointers that land on the 3D viewport. Returning true still
        // keeps this view as the target for those pointers, but Compose overlays
        // (D-pad, strafe) sit above this AndroidView and receive their own hits.
        surface.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            handleTouch(event)
            true
        }
        isClickable = false
        surface.isClickable = false
    }

    fun apply(state: RaidUiState) {
        renderer.apply(state)
    }

    fun destroy() {
        renderer.destroy()
    }

    private fun handleTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> twoFinger = false
            MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2) {
                twoFinger = true
                lastTwoX = (event.getX(0) + event.getX(1)) / 2f
                lastTwoY = (event.getY(0) + event.getY(1)) / 2f
            }
            MotionEvent.ACTION_MOVE -> if (event.pointerCount >= 2) {
                val cx = (event.getX(0) + event.getX(1)) / 2f
                val cy = (event.getY(0) + event.getY(1)) / 2f
                val dx = cx - lastTwoX
                val dy = cy - lastTwoY
                lastTwoX = cx
                lastTwoY = cy
                session.adjustOrbitYaw((-dx * 0.005f).toDouble())
                session.adjustOrbitPitch((dy * 0.004f).toDouble())
            }
            MotionEvent.ACTION_UP -> if (!twoFinger && event.pointerCount == 1) {
                renderer.tap(event.x, event.y)
            }
            MotionEvent.ACTION_POINTER_UP -> if (event.pointerCount <= 2) twoFinger = true
        }
    }
}
