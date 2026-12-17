package com.wesal.chat

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The photo/video grid of the "add status" screen: a camera tile
 * first, then the newest items of the phone gallery.
 */
class MediaGridAdapter(
    private val activity: AppCompatActivity,
    private val onCamera: () -> Unit,
    private val onPick: (MediaGallery.MediaItem) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var items: List<MediaGallery.MediaItem> = emptyList()
    private var withCameraTile: Boolean = true

    fun submit(list: List<MediaGallery.MediaItem>, cameraTile: Boolean = true) {
        items = list
        withCameraTile = cameraTile
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size + if (withCameraTile) 1 else 0

    override fun getItemViewType(position: Int): Int =
        if (withCameraTile && position == 0) TYPE_CAMERA else TYPE_MEDIA

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        return if (viewType == TYPE_CAMERA) {
            val root = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isFocusable = true
                contentDescription = "التقاط صورة بالكاميرا"
                setBackgroundColor(0xFF1B1530.toInt())
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(112)
                )
            }
            val icon = ImageView(activity).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setImageResource(R.drawable.ic_camera_white)
                setColorFilter(0xFFA855F7.toInt())
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            }
            root.addView(icon)
            root.addView(TextView(activity).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                text = "الكاميرا"
                textSize = 12f
                setTextColor(0xFFD9D2F2.toInt())
                setPadding(0, dp(6), 0, 0)
            })
            Motion.pressable(root)
            root.setOnClickListener { onCamera() }
            CameraVH(root)
        } else {
            val img = ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(112)
                )
            }
            MediaVH(img)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is MediaVH) {
            val item = items[position - if (withCameraTile) 1 else 0]
            holder.img.tag = item.id
            holder.img.contentDescription = if (item.isVideo) "اختيار مقطع فيديو" else "اختيار صورة"
            holder.img.isFocusable = true
            holder.img.setImageDrawable(null)
            Motion.pressable(holder.img)
            holder.img.setOnClickListener { onPick(item) }
            activity.lifecycleScope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    MediaGallery.loadThumbnail(activity, item, 400)
                }
                if (bmp != null && holder.img.tag == item.id) holder.img.setImageBitmap(bmp)
            }
        }
    }

    class CameraVH(view: View) : RecyclerView.ViewHolder(view)
    class MediaVH(val img: ImageView) : RecyclerView.ViewHolder(img)

    companion object {
        private const val TYPE_CAMERA = 0
        private const val TYPE_MEDIA = 1
    }
}
