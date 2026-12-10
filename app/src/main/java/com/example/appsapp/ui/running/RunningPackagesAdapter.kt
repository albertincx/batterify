package com.example.appsapp.ui.running

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.appsapp.R
import com.example.appsapp.RunningPackage
import com.example.appsapp.RunningPackageHelper
import android.content.Context
import android.widget.ImageButton
import androidx.appcompat.widget.PopupMenu
import android.content.ClipboardManager
import android.content.ClipData
import android.widget.Toast
import com.example.appsapp.HistoryHelper

class RunningPackagesAdapter(
    private val context: Context,
    private val allPackages: MutableList<RunningPackage>,
    private var allUserPackages: MutableList<RunningPackage> = mutableListOf(),
    private val onKillClick: (RunningPackage) -> Unit,
    private val onInfoClick: (RunningPackage) -> Unit,
    private val onSelectionChanged: () -> Unit
) : RecyclerView.Adapter<RunningPackagesAdapter.RunningPackageViewHolder>() {

    private var filteredPackages: List<RunningPackage> = emptyList()
    private var extraHiddenPackages: MutableList<RunningPackage> = mutableListOf()
    private var currentMode: Int = 0 // 0: All, 1: Hidden, 2: Installed
    private var filterPattern: Regex? = null
    private var hideGoogle: Boolean = false
    private var nonPlayStoreOnly: Boolean = false
    private var showClosedAndHidden: Boolean = false

    init {
        updateFilter(0)
    }

    fun setUserPackages(packages: List<RunningPackage>) {
        allUserPackages = packages.toMutableList()
        if (currentMode == 1 || currentMode == 2) {
            updateFilter(currentMode)
        }
    }

    fun setFilter(
        regex: String,
        hideGoogle: Boolean = this.hideGoogle,
        nonPlayStoreOnly: Boolean = this.nonPlayStoreOnly
    ) {
        this.hideGoogle = hideGoogle
        this.nonPlayStoreOnly = nonPlayStoreOnly
        filterPattern = try {
            if (regex.isNotEmpty()) Regex(regex, RegexOption.IGNORE_CASE) else null
        } catch (e: Exception) {
            null
        }
        updateFilter(currentMode)
    }

    fun setHideGoogle(hideGoogle: Boolean) {
        this.hideGoogle = hideGoogle
        updateFilter(currentMode)
    }

    fun setNonPlayStoreOnly(nonPlayStoreOnly: Boolean) {
        this.nonPlayStoreOnly = nonPlayStoreOnly
        updateFilter(currentMode)
    }

    fun updateFilter(mode: Int) {
        currentMode = mode
        val prefs = context.getSharedPreferences("batterify_prefs", Context.MODE_PRIVATE)
        showClosedAndHidden = prefs.getBoolean("show_closed_hidden", false)

        val baseList = when (mode) {
            0 -> if (showClosedAndHidden) {
                allPackages
            } else {
                allPackages.filter { !it.isFrozen && !it.isHidden }
            }
            1 -> {
                // Show all hidden apps from running, user packages, and persisted hidden_packages
                val persistedHidden = RunningPackageHelper.getHiddenPackages(context)
                val hiddenMarked = RunningPackageHelper.getHiddenMarkedPackages(context)
                val byPackage = LinkedHashMap<String, RunningPackage>()

                allPackages.forEach { pkg ->
                    val hidden = pkg.packageName in persistedHidden
                    pkg.isHidden = hidden
                    if (hidden && pkg.packageName !in byPackage) {
                        byPackage[pkg.packageName] = pkg
                    }
                }
                allUserPackages.forEach { pkg ->
                    val hidden = pkg.packageName in persistedHidden
                    pkg.isHidden = hidden
                    if (hidden && pkg.packageName !in byPackage) {
                        byPackage[pkg.packageName] = pkg
                    }
                }

                val remainingExtras = extraHiddenPackages
                    .filter { it.packageName in persistedHidden && it.packageName !in byPackage }
                    .toMutableList()
                remainingExtras.forEach {
                    if (it.packageName !in byPackage) {
                        byPackage[it.packageName] = it
                    }
                }

                persistedHidden.forEach { pkgName ->
                    if (pkgName !in byPackage) {
                        val isInstalled = RunningPackageHelper.isPackageInstalled(context, pkgName)
                        val isFrozen = !isInstalled || RunningPackageHelper.isPackageStopped(context, pkgName)
                        val item = RunningPackage(
                            packageName = pkgName,
                            processName = pkgName,
                            processId = -1,
                            appName = RunningPackageHelper.getApplicationLabel(context, pkgName),
                            isVisible = true,
                            isSelected = !isFrozen && pkgName in hiddenMarked,
                            isFrozen = isFrozen,
                            frozenTimestamp = if (isFrozen) 1L else 0L,
                            isHidden = true
                        )
                        remainingExtras.add(item)
                        byPackage[pkgName] = item
                    }
                }
                extraHiddenPackages = remainingExtras

                byPackage.values.sortedWith(Comparator { p1, p2 ->
                    if (p1.isFrozen != p2.isFrozen) {
                        p1.isFrozen.compareTo(p2.isFrozen)
                    } else {
                        p1.appName.compareTo(p2.appName, ignoreCase = true)
                    }
                })
            }
            2 -> allUserPackages.filter { !it.isHidden }
            else -> emptyList()
        }

        filteredPackages = if (mode == 2) {
            baseList.filter { item ->
                val excludedByRegex = filterPattern?.let { pattern ->
                    pattern.containsMatchIn(item.packageName) || pattern.containsMatchIn(item.appName)
                } ?: false
                val excludedByGoogle = hideGoogle && item.packageName.contains("com.google", ignoreCase = true)
                val excludedByPlayStore = nonPlayStoreOnly && item.isFromPlayStore
                !excludedByRegex && !excludedByGoogle && !excludedByPlayStore
            }
        } else {
            baseList
        }
        notifyDataSetChanged()
    }

    class RunningPackageViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val appNameTextView: TextView = itemView.findViewById(R.id.appNameTextView)
        val packageNameTextView: TextView = itemView.findViewById(R.id.packageNameTextView)
        val packageCheckBox: CheckBox = itemView.findViewById(R.id.packageCheckBox)
        val menuButton: ImageButton = itemView.findViewById(R.id.menuButton)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RunningPackageViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_running_package, parent, false)
        return RunningPackageViewHolder(view)
    }

    override fun onBindViewHolder(holder: RunningPackageViewHolder, position: Int) {
        val item = filteredPackages[position]
        bindRunningPackage(holder, item)
    }

    private fun bindRunningPackage(holder: RunningPackageViewHolder, runningPackage: RunningPackage) {
        // Remove listener first to avoid trigger when setting state
        holder.packageCheckBox.setOnCheckedChangeListener(null)
        holder.packageCheckBox.visibility = View.VISIBLE

        val displayAppName = if (runningPackage.appName.length > 50) {
            runningPackage.appName.substring(0, 30) + "..."
        } else {
            runningPackage.appName
        }

        holder.appNameTextView.text = displayAppName
        holder.packageNameTextView.text = runningPackage.packageName
        
        // Handle frozen state
        if (runningPackage.isFrozen) {
            holder.packageCheckBox.isEnabled = false
            holder.packageCheckBox.isChecked = false
            holder.itemView.alpha = 0.5f
            holder.appNameTextView.text = "$displayAppName (Dead)"
        } else {
            holder.packageCheckBox.isEnabled = true
            holder.itemView.alpha = 1.0f
        }
        
        if (!runningPackage.isFrozen) {
            holder.packageCheckBox.isChecked = runningPackage.isSelected
        }
        
        holder.packageCheckBox.setOnCheckedChangeListener { _, isChecked ->
            if (!runningPackage.isFrozen) {
                runningPackage.isSelected = isChecked
                if (currentMode == 1) {
                    RunningPackageHelper.setPackageHiddenMarked(context, runningPackage.packageName, isChecked)
                    allPackages.find { it.packageName == runningPackage.packageName }?.isSelected = isChecked
                    allUserPackages.find { it.packageName == runningPackage.packageName }?.isSelected = isChecked
                    extraHiddenPackages.find { it.packageName == runningPackage.packageName }?.isSelected = isChecked
                }
                onSelectionChanged()
            }
        }

        holder.itemView.setOnClickListener {
            if (!runningPackage.isFrozen) {
                holder.packageCheckBox.isChecked = !holder.packageCheckBox.isChecked
            }
        }
        
        holder.menuButton.setOnClickListener { view ->
            showPopupMenu(view, runningPackage)
        }
    }

    private fun showPopupMenu(view: View, runningPackage: RunningPackage) {
        val popup = PopupMenu(context, view)
        
        // Add items manually
        val hideTitle = if (runningPackage.isHidden) "Unhide" else "Hide"
        popup.menu.add(0, 1, 0, hideTitle)
        
        if (!runningPackage.isFrozen) {
            popup.menu.add(0, 2, 1, "Kill")
        }
        
        popup.menu.add(0, 3, 2, "Info")
        popup.menu.add(0, 4, 3, "Copy Package")
        popup.menu.add(0, 5, 4, "Add to list...")

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> { // Hide/Unhide
                    val targetHidden = !runningPackage.isHidden
                    if (targetHidden) {
                        RunningPackageHelper.hidePackage(context, runningPackage.packageName)
                    } else {
                        RunningPackageHelper.unhidePackage(context, runningPackage.packageName)
                    }
                    
                    // Sync status in all master lists
                    allPackages.find { it.packageName == runningPackage.packageName }?.let {
                        it.isHidden = targetHidden
                        if (!targetHidden) it.isSelected = false
                    }
                    allUserPackages.find { it.packageName == runningPackage.packageName }?.let {
                        it.isHidden = targetHidden
                        if (!targetHidden) it.isSelected = false
                    }
                    if (!targetHidden) {
                        extraHiddenPackages.removeAll { it.packageName == runningPackage.packageName }
                    }
                    
                    updateFilter(currentMode)
                    onSelectionChanged()
                    true
                }
                2 -> { // Kill
                    onKillClick(runningPackage)
                    true
                }
                3 -> { // Info
                    onInfoClick(runningPackage)
                    true
                }
                4 -> { // Copy Package
                    copyToClipboard(runningPackage.packageName)
                    true
                }
                5 -> { // Add to list
                    com.example.appsapp.AppListDialogHelper.showAddToListDialog(context, runningPackage.packageName, runningPackage.appName) {
                        onSelectionChanged()
                    }
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun copyToClipboard(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("package name", text)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(context, "Copied: $text", Toast.LENGTH_SHORT).show()
    }

    override fun getItemCount(): Int = filteredPackages.size
    
    fun selectAll(select: Boolean) {
        val changedPackages = mutableListOf<String>()
        filteredPackages.forEach { 
            if (it is RunningPackage && !it.isFrozen) {
                it.isSelected = select
                changedPackages.add(it.packageName)
            }
        }
        if (currentMode == 1 && changedPackages.isNotEmpty()) {
            RunningPackageHelper.setPackagesHiddenMarked(context, changedPackages, select)
            syncSelectionInLists(changedPackages, select)
        }
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun selectAllActive(select: Boolean) {
        val changedPackages = mutableListOf<String>()
        filteredPackages.forEach { 
            if (it is RunningPackage && !it.isFrozen && !it.isHidden) {
                it.isSelected = select
                changedPackages.add(it.packageName)
            }
        }
        if (currentMode == 1 && changedPackages.isNotEmpty()) {
            RunningPackageHelper.setPackagesHiddenMarked(context, changedPackages, select)
            syncSelectionInLists(changedPackages, select)
        }
        notifyDataSetChanged()
        onSelectionChanged()
    }

    private fun syncSelectionInLists(packageNames: Collection<String>, isSelected: Boolean) {
        val packageSet = packageNames.toSet()
        allPackages.forEach {
            if (it.packageName in packageSet && !it.isFrozen) {
                it.isSelected = isSelected
            }
        }
        allUserPackages.forEach {
            if (it.packageName in packageSet && !it.isFrozen) {
                it.isSelected = isSelected
            }
        }
        extraHiddenPackages.forEach {
            if (it.packageName in packageSet && !it.isFrozen) {
                it.isSelected = isSelected
            }
        }
    }

    fun getSelectedPackages(): List<RunningPackage> {
        return when (currentMode) {
            0 -> if (showClosedAndHidden) {
                allPackages.filter { it.isSelected && !it.isFrozen }
            } else {
                allPackages.filter { it.isSelected && !it.isFrozen && !it.isHidden }
            }
            1 -> (allPackages + allUserPackages + extraHiddenPackages)
                .distinctBy { it.packageName }
                .filter { it.isSelected && !it.isFrozen && it.isHidden }
            2 -> allUserPackages.filter { it.isSelected && !it.isFrozen && !it.isHidden }
            else -> emptyList()
        }
    }

    fun hasActivePackages(): Boolean {
        return when (currentMode) {
            0 -> if (showClosedAndHidden) {
                allPackages.any { !it.isFrozen }
            } else {
                allPackages.any { !it.isFrozen && !it.isHidden }
            }
            1 -> (allPackages + allUserPackages + extraHiddenPackages).any { !it.isFrozen && it.isHidden }
            2 -> allUserPackages.any { !it.isFrozen && !it.isHidden }
            else -> false
        }
    }

    fun updatePackageFrozen(packageName: String): Int {
        var recordedInHistory = false
        // Update in master list
        allPackages.find { it.packageName == packageName }?.let { pkg ->
            pkg.isFrozen = true
            pkg.isSelected = false
            pkg.frozenTimestamp = System.currentTimeMillis()
            HistoryHelper.addHistory(context, pkg.appName, pkg.packageName)
            recordedInHistory = true
        }

        // Update in user apps list
        allUserPackages.find { it.packageName == packageName }?.let { pkg ->
            pkg.isFrozen = true
            pkg.isSelected = false
            pkg.frozenTimestamp = System.currentTimeMillis()
            if (!recordedInHistory) {
                HistoryHelper.addHistory(context, pkg.appName, pkg.packageName)
                recordedInHistory = true
            }
        }

        // Update in extra hidden list
        extraHiddenPackages.find { it.packageName == packageName }?.let { pkg ->
            pkg.isFrozen = true
            pkg.isSelected = false
            pkg.frozenTimestamp = System.currentTimeMillis()
            if (!recordedInHistory) {
                HistoryHelper.addHistory(context, pkg.appName, pkg.packageName)
            }
        }

        // Re-sort user apps list
        allUserPackages.sortWith(Comparator { p1, p2 ->
            if (p1.isFrozen != p2.isFrozen) {
                p1.isFrozen.compareTo(p2.isFrozen)
            } else if (p1.isFrozen) {
                p2.frozenTimestamp.compareTo(p1.frozenTimestamp) // Recently frozen first
            } else {
                p1.appName.compareTo(p2.appName, ignoreCase = true)
            }
        })

        // Re-sort the master list
        allPackages.sortWith(Comparator { p1, p2 ->
            if (p1.isFrozen != p2.isFrozen) {
                p1.isFrozen.compareTo(p2.isFrozen)
            } else if (p1.isFrozen) {
                val freezeCompare = p2.frozenTimestamp.compareTo(p1.frozenTimestamp)
                if (freezeCompare != 0) freezeCompare else p1.appName.compareTo(p2.appName, ignoreCase = true)
            } else {
                val timeCompare = p2.lastTimeUsed.compareTo(p1.lastTimeUsed)
                if (timeCompare != 0) timeCompare else p1.appName.compareTo(p2.appName, ignoreCase = true)
            }
        })
        
        updateFilter(currentMode)
        return 0 // Index doesn't matter much as we re-filter everything
    }
}
