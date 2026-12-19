package com.wesal.chat

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Search affordance is a real list header, so it scrolls with conversations. */
class RoomsSearchHeaderAdapter(
    private val onSearch: () -> Unit,
    private val onMove: () -> Unit
) : RecyclerView.Adapter<RoomsSearchHeaderAdapter.HeaderHolder>() {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HeaderHolder =
        HeaderHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_rooms_search_header, parent, false))

    override fun onBindViewHolder(holder: HeaderHolder, position: Int) {
        holder.itemView.findViewById<View>(R.id.searchBar).apply {
            isFocusable = true
            contentDescription = "بحث في المحادثات والرسائل"
            setOnClickListener { onSearch() }
        }
        holder.itemView.findViewById<TextView>(R.id.searchHint).importantForAccessibility =
            View.IMPORTANT_FOR_ACCESSIBILITY_NO
        holder.itemView.findViewById<TextView>(R.id.btnMoveSearch).apply {
            isFocusable = true
            setOnClickListener { onMove() }
            setOnLongClickListener { onMove(); true }
        }
    }

    override fun getItemCount(): Int = 1
    class HeaderHolder(view: View) : RecyclerView.ViewHolder(view)
}
