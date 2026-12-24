package expo.modules.screentime

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import java.util.concurrent.Executors

/**
 * The picture behind a shield (`backgroundImage`). It must never cost the
 * shield its first frame, the one that covers the blocked app, so nothing of
 * it runs before that frame is on screen: [show] waits for the frame to be
 * committed, decodes at [ShieldAppearance.Picture.MAX_WIDTH] on a thread of
 * its own, and fades the picture in behind the texts. Whatever goes wrong,
 * the plain shield stays as it is. Nothing is kept: the bitmap lives as long
 * as its view (the engine's process runs around the clock).
 */
internal object ShieldPicture {
  private const val FADE_MS = 300L

  private val decoder = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "expo-st-shield-picture").apply { isDaemon = true } }

  /**
   * Shows [picture] at the back of [root] once the frame about to be drawn
   * is on screen. Call when the shield's views were just added. [current] is
   * asked before the picture goes in: false once the shield is finishing or
   * was rendered again.
   */
  fun show(root: FrameLayout, picture: ShieldAppearance.Picture, target: String, current: () -> Boolean) {
    afterFrame(root) {
      if (!current()) return@afterFrame
      val context = root.context.applicationContext
      decoder.execute {
        val started = SystemClock.uptimeMillis()
        val bitmap = decode(context, picture) ?: return@execute
        val decodeMs = SystemClock.uptimeMillis() - started
        root.post {
          if (!current()) return@post
          add(root, picture, bitmap)
          Log.i(EngineController.TAG, "shield-picture target=${LogNames.app(context, target)} at=${System.currentTimeMillis()} decodeMs=$decodeMs size=${bitmap.width}x${bitmap.height}")
        }
      }
    }
  }

  /** Runs [block] on the main thread once the next frame of [view] is committed (Android 10+), or drawn. */
  private fun afterFrame(view: View, block: () -> Unit) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      view.viewTreeObserver.registerFrameCommitCallback { view.post(block) }
      return
    }
    // Posted from the draw, so it runs once the frame has left the main thread; the second post lets it reach the screen.
    view.viewTreeObserver.addOnDrawListener(object : android.view.ViewTreeObserver.OnDrawListener {
      private var seen = false

      override fun onDraw() {
        if (seen) return
        seen = true
        view.post {
          view.viewTreeObserver.removeOnDrawListener(this)
          view.post(block)
        }
      }
    })
  }

  private fun decode(context: Context, picture: ShieldAppearance.Picture): Bitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.assets.open(picture.asset).use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0) {
      Log.w(EngineController.TAG, "shield picture: '${picture.asset}' is not an image")
      null
    } else {
      val sample = ShieldAppearance.Picture.sampleSize(bounds.outWidth)
      val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        // The rest of the way down to MAX_WIDTH, in the decoder.
        if (bounds.outWidth / sample > ShieldAppearance.Picture.MAX_WIDTH) {
          inScaled = true
          inDensity = bounds.outWidth / sample
          inTargetDensity = ShieldAppearance.Picture.MAX_WIDTH
        }
      }
      // The density only drove the scaling: the view sizes the picture.
      context.assets.open(picture.asset).use { BitmapFactory.decodeStream(it, null, options) }?.apply { density = Bitmap.DENSITY_NONE }
    }
  } catch (e: Exception) {
    Log.w(EngineController.TAG, "shield picture not loaded: ${e.javaClass.simpleName}: ${e.message}")
    null
  } catch (e: OutOfMemoryError) {
    Log.w(EngineController.TAG, "shield picture not loaded: out of memory")
    null
  }

  private fun add(root: FrameLayout, picture: ShieldAppearance.Picture, bitmap: Bitmap) {
    val view = ImageView(root.context).apply {
      scaleType = ImageView.ScaleType.CENTER_CROP
      setImageBitmap(bitmap)
      picture.androidMatrix()?.let { colorFilter = ColorMatrixColorFilter(ColorMatrix(it)) }
      picture.veil?.let { foreground = ColorDrawable(it) }
      importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    // Behind the column, whose touches and texts are untouched.
    root.addView(view, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    val animated = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled()
    if (!animated) return
    view.alpha = 0f
    view.animate().alpha(1f).setDuration(FADE_MS).start()
  }
}
