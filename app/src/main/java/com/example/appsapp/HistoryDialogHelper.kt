package com.example.appsapp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.appsapp.databinding.DialogHistoryBinding
import com.example.appsapp.ui.history.HistoryAdapter
import com.example.appsapp.ui.history.HistoryListRow
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object HistoryDialogHelper {

    fun show(activity: AppCompatActivity) {
        val binding = DialogHistoryBinding.inflate(activity.layoutInflater)
        var dialogRef: AlertDialog? = null

        lateinit var adapter: HistoryAdapter

        fun refreshHistory() {
            val history = HistoryHelper.getHistory(activity)
            val clearButton = dialogRef?.getButton(DialogInterface.BUTTON_NEUTRAL)

            if (history.isEmpty()) {
                binding.historyCountText.visibility = View.GONE
                binding.historyRecyclerView.visibility = View.GONE
                binding.emptyStateLayout.visibility = View.VISIBLE
                clearButton?.visibility = View.GONE
                adapter.submitRows(emptyList())
                return
            }

            binding.historyCountText.visibility = View.VISIBLE
            binding.historyRecyclerView.visibility = View.VISIBLE
            binding.emptyStateLayout.visibility = View.GONE
            clearButton?.visibility = View.VISIBLE

            binding.historyCountText.text = if (history.size == 1) {
                activity.getString(R.string.history_count_one)
            } else {
                activity.getString(R.string.history_count_many, history.size)
            }

            adapter.submitRows(buildGroupedRows(activity, history))
        }

        adapter = HistoryAdapter(activity) { item, anchor ->
            showItemMenu(activity, item, anchor) {
                refreshHistory()
            }
        }

        binding.historyRecyclerView.layoutManager = LinearLayoutManager(activity)
        binding.historyRecyclerView.adapter = adapter

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.menu_history)
            .setView(binding.root)
            .setNeutralButton(R.string.history_clear, null)
            .setPositiveButton(R.string.settings_done, null)
            .create()

        dialogRef = dialog
        dialog.show()

        dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setOnClickListener {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.history_clear_confirm_title)
                .setMessage(R.string.history_clear_confirm_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.history_clear) { _, _ ->
                    HistoryHelper.clearHistory(activity)
                    refreshHistory()
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.history_cleared),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                .show()
        }

        refreshHistory()
    }

    private fun buildGroupedRows(context: Context, items: List<HistoryItem>): List<HistoryListRow> {
        val rows = mutableListOf<HistoryListRow>()

        val topApps = HistoryHelper.getTopStoppedApps(context, limit = 5)
        if (topApps.isNotEmpty()) {
            rows.add(HistoryListRow.Header(context.getString(R.string.history_top_section)))
            topApps.forEach { topItem ->
                rows.add(HistoryListRow.Entry(topItem))
            }
        }

        val todayCal = Calendar.getInstance()
        val yesterdayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        val sameYearFormat = SimpleDateFormat("MMM d", Locale.getDefault())
        val otherYearFormat = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())

        var lastSection: String? = null
        val itemCal = Calendar.getInstance()

        for (item in items) {
            itemCal.timeInMillis = item.timestamp
            val sectionTitle = when {
                isSameDay(itemCal, todayCal) -> context.getString(R.string.history_today)
                isSameDay(itemCal, yesterdayCal) -> context.getString(R.string.history_yesterday)
                itemCal.get(Calendar.YEAR) == todayCal.get(Calendar.YEAR) ->
                    sameYearFormat.format(Date(item.timestamp))
                else -> otherYearFormat.format(Date(item.timestamp))
            }

            if (sectionTitle != lastSection) {
                rows.add(HistoryListRow.Header(sectionTitle))
                lastSection = sectionTitle
            }
            rows.add(HistoryListRow.Entry(item))
        }

        return rows
    }

    private fun isSameDay(a: Calendar, b: Calendar): Boolean {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    }

    private fun showItemMenu(
        activity: AppCompatActivity,
        item: HistoryItem,
        anchor: View,
        onRemoved: () -> Unit
    ) {
        val popup = PopupMenu(activity, anchor)
        popup.menu.add(0, 1, 0, activity.getString(R.string.history_action_copy_package))
        popup.menu.add(0, 2, 1, activity.getString(R.string.history_action_app_info))
        popup.menu.add(0, 3, 2, activity.getString(R.string.history_action_remove))

        popup.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                1 -> {
                    val clipboard =
                        activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = ClipData.newPlainText("package name", item.packageName)
                    clipboard.setPrimaryClip(clip)
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.history_copied, item.packageName),
                        Toast.LENGTH_SHORT
                    ).show()
                    true
                }
                2 -> {
                    try {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:${item.packageName}")
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        activity.startActivity(intent)
                    } catch (_: Exception) {
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.history_open_app_info_error),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    true
                }
                3 -> {
                    HistoryHelper.removeHistoryItem(activity, item.packageName)
                    onRemoved()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }
}
