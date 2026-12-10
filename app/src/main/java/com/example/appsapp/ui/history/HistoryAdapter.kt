package com.example.appsapp.ui.history

import android.content.Context
import android.graphics.drawable.Drawable
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.appsapp.HistoryItem
import com.example.appsapp.R
import java.util.Date

sealed class HistoryListRow {
    data class Header(val title: String) : HistoryListRow()
    data class Entry(val item: HistoryItem) : HistoryListRow()
}

class HistoryAdapter(
    private val context: Context,
    private val onItemMenuClick: (HistoryItem, View) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_ENTRY = 1
    }

    private var rows: List<HistoryListRow> = emptyList()
    private val iconCache = mutableMapOf<String, Drawable?>()
    private val timeFormat = DateFormat.getTimeFormat(context)

    fun submitRows(newRows: List<HistoryListRow>) {
        rows = newRows
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int {
        return when (rows[position]) {
            is HistoryListRow.Header -> VIEW_TYPE_HEADER
            is HistoryListRow.Entry -> VIEW_TYPE_ENTRY
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_HEADER -> {
                val view = inflater.inflate(R.layout.item_history_header, parent, false)
                HeaderViewHolder(view)
            }
            else -> {
                val view = inflater.inflate(R.layout.item_history, parent, false)
                EntryViewHolder(view)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is HistoryListRow.Header -> (holder as HeaderViewHolder).bind(row)
            is HistoryListRow.Entry -> (holder as EntryViewHolder).bind(row.item)
        }
    }

    override fun getItemCount(): Int = rows.size

    private fun loadAppIcon(packageName: String): Drawable? {
        if (iconCache.containsKey(packageName)) {
            return iconCache[packageName]
        }
        val icon = try {
            context.packageManager.getApplicationIcon(packageName)
        } catch (_: Exception) {
            null
        }
        iconCache[packageName] = icon
        return icon
    }

    private class HeaderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val dateHeaderText: TextView = itemView.findViewById(R.id.dateHeaderText)

        fun bind(header: HistoryListRow.Header) {
            dateHeaderText.text = header.title
        }
    }

    private inner class EntryViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val appIconImageView: ImageView = itemView.findViewById(R.id.appIconImageView)
        private val appNameTextView: TextView = itemView.findViewById(R.id.appNameTextView)
        private val packageNameTextView: TextView = itemView.findViewById(R.id.packageNameTextView)
        private val countBadgeTextView: TextView = itemView.findViewById(R.id.countBadgeTextView)
        private val timeBadgeTextView: TextView = itemView.findViewById(R.id.timeBadgeTextView)
        private val menuButton: ImageButton = itemView.findViewById(R.id.menuButton)

        fun bind(item: HistoryItem) {
            appNameTextView.text = item.appName
            packageNameTextView.text = item.packageName
            timeBadgeTextView.text = timeFormat.format(Date(item.timestamp))
            if (item.stopCount > 1) {
                countBadgeTextView.visibility = View.VISIBLE
                countBadgeTextView.text = context.getString(R.string.history_stop_count, item.stopCount)
            } else {
                countBadgeTextView.visibility = View.GONE
            }

            val icon = loadAppIcon(item.packageName)
            if (icon != null) {
                appIconImageView.setImageDrawable(icon)
            } else {
                appIconImageView.setImageResource(R.drawable.ic_app_placeholder)
            }

            itemView.setOnClickListener { onItemMenuClick(item, menuButton) }
            menuButton.setOnClickListener { onItemMenuClick(item, menuButton) }
        }
    }
}
