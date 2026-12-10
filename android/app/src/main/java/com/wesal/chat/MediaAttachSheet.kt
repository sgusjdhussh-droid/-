package com.wesal.chat

import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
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
 * The attachment sheet, the way WhatsApp does it: the camera comes
 * first, a row of round actions under it and the phone's newest media
 * right underneath them.
 *
 * A long press on a picture starts the multi-select: every tap then
 * picks one more picture and the bar at the bottom sends them all at
 * once.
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

    /**
     * The sheet that is currently up. Re-showing after the gallery
     * permission grant used to stack a SECOND dialog on top of the first
     * one (the old sheet was never dismissed) — the window dance that
     * followed could wedge the app. Always close the previous one first.
     */
    private var current: BottomSheetDialog? = null

    fun show(
        activity: AppCompatActivity,
        actions: List<Action>,
        onCamera: () -> Unit,
        onPickImage: (Uri) -> Unit,
        onPickVideo: (Uri) -> Unit,
        onPickMany: (List<Uri>) -> Unit,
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

        // ---- the newest media, right under the actions ----
        val galleryBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val gallery = RecyclerView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(240)
            )
            isNestedScrollingEnabled = true
            clipToPadding = false
        }
        galleryBox.addView(gallery)
        root.addView(galleryBox)

        // The pictures the user picked (filled by the adapter).
        var pickedItems: List<MediaGallery.MediaItem> = emptyList()

        // ---- the multi-select bar ----
        val selectBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            visibility = View.GONE
        }
        val countLabel = TextView(activity).apply {
            textSize = 13.5f
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
        }
        selectBar.addView(countLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sendBtn = MaterialButton(activity).apply {
            text = "إرسال"
            setOnClickListener {
                val picked = pickedItems
                if (picked.isEmpty()) return@setOnClickListener
                sheet.dismiss()
                onPickMany(picked.map { MediaGallery.uriFor(activity, it) })
            }
        }
        selectBar.addView(sendBtn)
        root.addView(selectBar)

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

        // The adapter is created after the bar it refreshes, so it is
        // declared first (a local value cannot be used before it exists).
        lateinit var adapter: MediaSheetAdapter

        fun refreshSelectBar() {
            pickedItems = adapter.selectedItems()
            val count = adapter.selectedCount()
            if (count > 0) {
                selectBar.visibility = View.VISIBLE
                countLabel.text = "اخترت $count عنصر"
            } else {
                selectBar.visibility = View.GONE
                adapter.isMultiSelect = false
            }
            adapter.notifyDataSetChanged()
        }

        adapter = MediaSheetAdapter(
            activity = activity,
            onPick = { item ->
                if (adapter.isMultiSelect) {
                    adapter.toggle(item)
                    refreshSelectBar()
                } else {
                    sheet.dismiss()
                    val uri = MediaGallery.uriFor(activity, item)
                    if (item.isVideo) onPickVideo(uri) else onPickImage(uri)
                }
            },
            onLongPress = { item ->
                adapter.isMultiSelect = true
                adapter.toggle(item)
                refreshSelectBar()
            }
        )

        gallery.layoutManager = GridLayoutManager(activity, 3)
        gallery.adapter = adapter

        if (MediaGallery.hasPermission(activity)) {
            activity.lifecycleScope.launch {
                val items = withContext(Dispatchers.IO) {
                    val photos = MediaGallery.recentPhotos(activity, 60)
                    val videos = if (MediaGallery.hasVideoPermission(activity)) {
                        MediaGallery.recentVideos(activity, 20)
                    } else {
                        emptyList()
                    }
                    (photos + videos).sortedByDescending { it.dateAdded }
                }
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

        // Close a previous instance first (see `current`): after the
        // gallery permission is granted the activity re-shows the sheet,
        // and two stacked dialogs could wedge the app.
        try {
            current?.dismiss()
        } catch (_: Throwable) {
        }
        current = sheet
        sheet.setOnDismissListener {
            if (current === sheet) current = null
        }
        sheet.show()
        sheet.behavior?.peekHeight = (activity.resources.displayMetrics.heightPixels * 0.75).toInt()
    }
}

/**
 * The media grid of the attachment sheet: the newest media of the
 * phone. A long press starts the multi-select.
 */
class MediaSheetAdapter(
    private val activity: AppCompatActivity,
    private val onPick: (MediaGallery.MediaItem) -> Unit,
    private val onLongPress: (MediaGallery.MediaItem) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var items: List<MediaGallery.MediaItem> = emptyList()
    private val selected = LinkedHashSet<Long>()

    /** True while the user is picking more than one picture. */
    var isMultiSelect: Boolean = false

    fun submit(list: List<MediaGallery.MediaItem>) {
        items = list
        notifyDataSetChanged()
    }

    fun toggle(item: MediaGallery.MediaItem) {
        if (!selected.add(item.id)) selected.remove(item.id)
    }

    fun selectedCount(): Int = selected.size

    fun selectedItems(): List<MediaGallery.MediaItem> =
        items.filter { selected.contains(it.id) }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val density = activity.resources.displayMetrics.density
        val frame = FrameLayout(activity).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (104 * density).toInt()
            )
        }
        val img = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        frame.addView(img)
        // The tick that shows a picked picture.
        val tick = TextView(activity).apply {
            text = "✓"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0xFF25D366.toInt())
            }
            layoutParams = FrameLayout.LayoutParams((24 * density).toInt(), (24 * density).toInt()).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = (5 * density).toInt()
                marginEnd = (5 * density).toInt()
            }
            visibility = View.GONE
        }
        frame.addView(tick)
        // The little video marker.
        val videoBadge = TextView(activity).apply {
            text = "▶"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0x99000000.toInt())
            }
            layoutParams = FrameLayout.LayoutParams((24 * density).toInt(), (24 * density).toInt()).apply {
                gravity = Gravity.BOTTOM or Gravity.START
                bottomMargin = (5 * density).toInt()
                marginStart = (5 * density).toInt()
            }
            visibility = View.GONE
        }
        frame.addView(videoBadge)
        return Holder(img, tick, videoBadge)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val holder = holder as Holder
        val item = items[position]
        holder.img.tag = item.id
        holder.img.setImageDrawable(null)
        Motion.pressable(holder.img)
        holder.img.setOnClickListener { onPick(item) }
        holder.img.setOnLongClickListener {
            onLongPress(item)
            true
        }
        holder.tick.visibility = if (selected.contains(item.id)) View.VISIBLE else View.GONE
        holder.videoBadge.visibility = if (item.isVideo) View.VISIBLE else View.GONE
        activity.lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { MediaGallery.loadThumbnail(activity, item, 320) }
            if (bmp != null && holder.img.tag == item.id) holder.img.setImageBitmap(bmp)
        }
    }

    class Holder(
        val img: ImageView,
        val tick: TextView,
        val videoBadge: TextView
    ) : RecyclerView.ViewHolder(img)
}
