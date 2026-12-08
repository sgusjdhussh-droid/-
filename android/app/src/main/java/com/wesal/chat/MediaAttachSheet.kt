package com.wesal.chat

import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The attachment sheet, the way WhatsApp does it: a row of round
 * actions on top (camera, gallery, music, …) and the phone's newest
 * photos right underneath them.
 *
 * The gallery needs the photos permission; when it is refused the
 * system photo picker is used instead — the sheet never blocks.
 */
object MediaAttachSheet {

    /** One action of the top row. */
    data class Action(
        val label: String,
        val icon: Int,
        val onClick: () -> Unit
    )

    fun show(
        activity: AppCompatActivity,
        actions: List<Action>,
        onCamera: () -> Unit,
        onPickImage: (Uri) -> Unit,
        onPickVideo: (Uri) -> Unit,
        onRequestPermission: () -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val sheet = BottomSheetDialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(12))
        }

        // ---- the round actions row ----
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val all = ArrayList(actions)
        all.add(0, Action("الكاميرا", R.drawable.ic_camera_white) { onCamera() })
        for (action in all) {
            val cell = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setPadding(dp(2), dp(4), dp(2), dp(4))
                Motion.pressable(this)
                setOnClickListener { action.onClick() }
            }
            cell.addView(ImageView(activity).apply {
                setImageResource(action.icon)
                setColorFilter(0xFFFFFFFF.toInt())
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(0xFF241B3D.toInt())
                }
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                setPadding(dp(11), dp(11), dp(11), dp(11))
            })
            cell.addView(TextView(activity).apply {
                text = action.label
                textSize = 10.5f
                gravity = Gravity.CENTER
                maxLines = 1
                setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
                setPadding(0, dp(4), 0, 0)
            })
            row.addView(cell)
        }
        root.addView(row)

        // ---- the newest photos, right under the actions ----
        val galleryBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val gallery = RecyclerView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(230)
            )
            isNestedScrollingEnabled = true
            clipToPadding = false
        }
        galleryBox.addView(gallery)
        root.addView(galleryBox)

        val permissionBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
            visibility = View.GONE
        }
        permissionBox.addView(TextView(activity).apply {
            text = "اسمح بالوصول للمعرض تشوف صورك الأخيرة — أو استخدم منتقي النظام"
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
        })
        permissionBox.addView(MaterialButton(activity).apply {
            text = "السماح"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener { onRequestPermission() }
        })
        galleryBox.addView(permissionBox)

        sheet.setContentView(root)
        Motion.pressAll(root)

        val adapter = MediaSheetAdapter(
            activity = activity,
            onPick = { item ->
                sheet.dismiss()
                if (item.isVideo) onPickVideo(MediaGallery.uriFor(activity, item))
                else onPickImage(MediaGallery.uriFor(activity, item))
            }
        )
        gallery.layoutManager = GridLayoutManager(activity, 3)
        gallery.adapter = adapter

        if (MediaGallery.hasPermission(activity)) {
            activity.lifecycleScope.launch {
                val items = withContext(Dispatchers.IO) { MediaGallery.recentPhotos(activity, 30) }
                if (items.isEmpty()) {
                    permissionBox.visibility = View.VISIBLE
                    gallery.visibility = View.GONE
                } else {
                    adapter.submit(items)
                }
            }
        } else {
            permissionBox.visibility = View.VISIBLE
            gallery.visibility = View.GONE
        }

        sheet.show()
        sheet.behavior?.peekHeight = (activity.resources.displayMetrics.heightPixels * 0.72).toInt()
    }
}

/**
 * The photo grid of the attachment sheet: the newest photos of the
 * phone, one tap sends them.
 */
class MediaSheetAdapter(
    private val activity: AppCompatActivity,
    private val onPick: (MediaGallery.MediaItem) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var items: List<MediaGallery.MediaItem> = emptyList()

    fun submit(list: List<MediaGallery.MediaItem>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val density = activity.resources.displayMetrics.density
        val img = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (104 * density).toInt()
            )
        }
        return Holder(img)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val holder = holder as Holder
        val item = items[position]
        holder.img.tag = item.id
        holder.img.setImageDrawable(null)
        Motion.pressable(holder.img)
        holder.img.setOnClickListener { onPick(item) }
        activity.lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { MediaGallery.loadThumbnail(activity, item, 320) }
            if (bmp != null && holder.img.tag == item.id) holder.img.setImageBitmap(bmp)
        }
    }

    class Holder(val img: ImageView) : RecyclerView.ViewHolder(img)
}
