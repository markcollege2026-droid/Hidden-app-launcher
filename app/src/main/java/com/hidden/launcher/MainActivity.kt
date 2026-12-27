package com.hidden.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.Uri
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.DragEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewAnimationUtils
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.hypot

/**
 * Main launcher screen.
 * Displays ONLY selected apps in a compact grid, plus groups.
 * Groups show closed folder with mini-preview, tap expands via animated overlay (dimmed/blurred background)
 * to scrollable grid (3x3/4x4) on customizable panel.
 * Once grouped, long-pressing an app inside the open folder shrinks folder back to icon
 * with option to place in available slot (empty area) or back in group (drop on group).
 */
class MainActivity : AppCompatActivity() {

    private lateinit var prefsHelper: PrefsHelper
    private lateinit var appRepository: AppRepository

    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: View
    private lateinit var emptyText: TextView
    private lateinit var emptyButton: Button
    private lateinit var toolbar: Toolbar
    private lateinit var hintText: TextView
    private lateinit var loadingIndicator: View
    private lateinit var searchBar: View
    private lateinit var searchEdit: EditText
    private lateinit var noResultsText: TextView

    private lateinit var adapter: MainAdapter

    // ---- Refresh / loading coordination ----
    private val refreshScheduler = RefreshScheduler()
    private val uiHandler = Handler(Looper.getMainLooper())
    private var refreshExecutor: ExecutorService? = null
    private var iconExecutor: ExecutorService? = null
    private var firstResume = true
    private var isResumed = false
    private var packagesChangedFlag = false
    private var packageReceiverRegistered = false
    private var awaitingSettingsResult = false

    // Folder overlay views
    private lateinit var folderOverlay: View
    private lateinit var folderDim: View
    private lateinit var folderCardPanel: View
    private lateinit var folderTitle: TextView
    private lateinit var folderClose: View
    private lateinit var folderRecycler: RecyclerView
    private lateinit var folderContentAdapter: FolderContentAdapter

    private var currentItems: List<MainItem> = emptyList()

    // Backup export/import via the system file picker: no storage permission.
    private val exportBackupLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) writeBackup(uri)
        }
    private val importBackupLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) readBackup(uri)
        }
    /** Unfiltered grid items; [currentItems] is what search currently shows. */
    private var allItems: List<MainItem> = emptyList()
    private var currentOpenGroup: AppGroup? = null
    /** Incremented on every folder open/close so a stale close animation
     *  can never hide (or strand the dim of) a later overlay state. */
    private var folderOverlayGeneration = 0
    private var anchorViewForAnimation: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefsHelper = PrefsHelper(this)
        appRepository = AppRepository.create(this)

        toolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.title = getString(R.string.app_name)

        recyclerView = findViewById(R.id.recyclerView)
        emptyView = findViewById(R.id.emptyView)
        emptyText = findViewById(R.id.emptyText)
        emptyButton = findViewById(R.id.emptyButton)
        hintText = findViewById(R.id.hintText)
        loadingIndicator = findViewById(R.id.loadingIndicator)
        searchBar = findViewById(R.id.searchBar)
        searchEdit = findViewById(R.id.searchEdit)
        noResultsText = findViewById(R.id.noResultsText)
        findViewById<ImageButton>(R.id.searchClose).setOnClickListener { closeSearch() }
        searchEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applySearchFilter()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        folderOverlay = findViewById(R.id.folderOverlay)
        folderDim = findViewById(R.id.folderDim)
        folderCardPanel = findViewById(R.id.folderCardPanel)
        folderTitle = findViewById(R.id.folderTitle)
        folderClose = findViewById(R.id.folderClose)
        folderRecycler = findViewById(R.id.folderRecycler)

        folderContentAdapter = FolderContentAdapter(
            onAppClicked = { display -> launchApp(display) },
            onAppLongClicked = { display ->
                currentOpenGroup?.let { group ->
                    showRemoveFromGroupDialog(display, group)
                }
            },
            onAppInfoClicked = { display -> openAppInfo(display.packageName) },
            onMemberReorder = { draggedPkg, targetPkg, before ->
                currentOpenGroup?.let { group ->
                    if (prefsHelper.reorderGroupMember(
                            group.id, draggedPkg, targetPkg, before
                        )
                    ) {
                        // Refresh re-renders the open folder in the new
                        // member order and updates the folder preview.
                        refreshApps()
                    }
                }
            },
            iconLookup = { pkg -> appRepository.getCachedIcon(pkg) }
        )
        folderRecycler.layoutManager = GridLayoutManager(this, calculateFolderSpanCount())
        folderRecycler.adapter = folderContentAdapter
        folderRecycler.itemAnimator = null // see recyclerView note: no alpha fades

        folderDim.setOnClickListener { closeFolderOverlay() }
        folderClose.setOnClickListener { closeFolderOverlay() }
        folderCardPanel.setOnClickListener { /* consume */ }
        setupFolderDropOut()

        adapter = MainAdapter(
            onAppClicked = { display -> launchApp(display) },
            onAppLongClicked = { display -> showRemoveFromLauncherDialog(display) },
            onAppInfoClicked = { display -> openAppInfo(display.packageName) },
            onGroupClicked = { group, members, anchor -> openFolderOverlay(group, members, anchor) },
            onGroupLongClicked = { group -> showGroupOptions(group) },
            onAppDroppedOnto = { dragged, target -> handleDrop(dragged, target) },
            onReorder = { dragged, target, before -> handleReorder(dragged, target, before) },
            onRemoveFromGroupDropped = { groupId, pkg, target -> handleRemoveDropOnTarget(groupId, pkg, target) },
            iconLookup = { pkg -> appRepository.getCachedIcon(pkg) }
        )

        recyclerView.layoutManager = GridLayoutManager(
            this,
            PrefsHelper.resolveSpanCount(prefsHelper.getGridColumns(), calculateSpanCount())
        )
        recyclerView.adapter = adapter
        // No item animations: every keystroke re-submits the filtered list,
        // and DefaultItemAnimator's add/remove/change fades fight the
        // tiles' resting alpha (interrupted fades strand tiles dimmed or
        // blank). Instant updates also suit a performance-first launcher.
        recyclerView.itemAnimator = null
        adapter.showLabels = prefsHelper.getShowLabels()
        folderContentAdapter.showLabels = prefsHelper.getShowLabels()

        // Enable dropping removed group member onto empty slots (available slot) or back onto group
        setupMainGridDropForRemove()

        emptyButton.setOnClickListener { openSettings() }

        findViewById<View>(R.id.rootView).setOnLongClickListener {
            if (folderOverlay.visibility == View.VISIBLE) {
                closeFolderOverlay()
                true
            } else {
                openSettings()
                true
            }
        }
        emptyView.setOnLongClickListener {
            openSettings()
            true
        }

        recyclerView.setOnLongClickListener {
            if (allItems.isEmpty()) {
                openSettings()
                true
            } else false
        }

        hintText.text = getString(R.string.hint_long_press_settings) + " • " + getString(R.string.drag_to_group_hint)

        refreshExecutor = Executors.newSingleThreadExecutor()
        iconExecutor = Executors.newSingleThreadExecutor()

        // Paint synchronously from prefs + persistent metadata cache: real labels when
        // known, lightweight skeleton tiles otherwise. The "No apps selected" empty
        // state is only ever shown when the selection really is empty.
        renderInitialState()
        registerPackageReceiver()
    }

    /**
     * State shown on the very first frame, before any PackageManager work happens.
     * SharedPreferences + the small metadata cache are all that is read here.
     */
    private fun renderInitialState() {
        val selected = prefsHelper.getSelectedPackages()
        if (HomeState.initialState(selected) == HomeUiState.EMPTY) {
            showEmptyState()
            return
        }
        val displays = PrefsHelper.applyCustomLabels(
            AppRepository.buildSelectedDisplays(
                selectedPackages = selected,
                cachedMetadata = appRepository.readCachedMetadata(),
                availability = emptyMap(),
                iconLookup = { pkg -> appRepository.getCachedIcon(pkg) }
            ),
            prefsHelper.getCustomLabels()
        )
        val items = PrefsHelper.buildDisplayItems(
            displays, prefsHelper.getGroups(),
            prefsHelper.getSortMode(), prefsHelper.getLastLaunched(),
            prefsHelper.getHomeOrder()
        )
        showGrid(items)
        setLoading(displays.any { it.isPlaceholder })
    }

    private fun setupMainGridDropForRemove() {
        // Handle drops on empty slots (RecyclerView background) for removal — place in available slot
        val emptySlotDragListener = View.OnDragListener { v, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> {
                    val isRemove = event.clipDescription?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true &&
                            event.clipData?.getItemAt(0)?.text?.startsWith("remove:") == true
                    isRemove
                }
                DragEvent.ACTION_DRAG_ENTERED -> {
                    v.setBackgroundColor(Color.parseColor("#1100BCD4"))
                    true
                }
                DragEvent.ACTION_DRAG_EXITED -> {
                    v.setBackgroundColor(Color.TRANSPARENT)
                    true
                }
                DragEvent.ACTION_DROP -> {
                    v.setBackgroundColor(Color.TRANSPARENT)
                    val text = event.clipData?.getItemAt(0)?.text?.toString() ?: ""
                    if (text.startsWith("remove:")) {
                        val parts = text.split(":", limit = 3)
                        if (parts.size == 3) {
                            val gid = parts[1]
                            val pkg = parts[2]
                            // Place in available slot — remove from old group, become standalone
                            handleRemoveFromGroup(gid, pkg)
                        }
                    }
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    v.setBackgroundColor(Color.TRANSPARENT)
                    true
                }
                else -> false
            }
        }
        recyclerView.setOnDragListener(emptySlotDragListener)
        // Also allow dropping on root empty area (outside RecyclerView padding)
        findViewById<View>(R.id.rootView).setOnDragListener { v, event ->
            // Only handle if not already handled by recyclerView; we delegate to same logic
            // To avoid double-handling, check if drop is outside recyclerView bounds
            // For simplicity, let recyclerView handle; root only handles if recyclerView didn't
            false
        }
    }

    /**
     * Dragging a folder member outside the member grid removes it from the
     * group (it becomes a standalone tile): drop on the dimmed background
     * or on empty panel space. Dropping on another member reorders instead
     * (FolderContentAdapter); dropping back on itself does nothing.
     */
    private fun setupFolderDropOut() {
        val dropOutListener = View.OnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED ->
                    event.clipDescription?.label?.toString() == "group_member"
                DragEvent.ACTION_DROP -> {
                    val text = event.clipData?.getItemAt(0)?.text?.toString() ?: ""
                    val parts = text.split(":", limit = 3)
                    if (parts.size == 3 && parts[0] == "remove") {
                        handleRemoveFromGroup(parts[1], parts[2])
                    }
                    true
                }
                DragEvent.ACTION_DRAG_ENTERED,
                DragEvent.ACTION_DRAG_LOCATION,
                DragEvent.ACTION_DRAG_EXITED,
                DragEvent.ACTION_DRAG_ENDED -> true
                else -> false
            }
        }
        folderDim.setOnDragListener(dropOutListener)
        folderCardPanel.setOnDragListener(dropOutListener)
    }

    private fun handleRemoveDropOnTarget(groupId: String, pkg: String, target: MainItem?) {
        // Called when a grouped app is dragged and dropped onto a main-grid target
        // Options: place in available slot (target is App and not same group) -> remove
        // Place back in group (target is same group) -> keep, do nothing
        if (target is MainItem.Group && target.group.id == groupId) {
            // Dropped back onto its own group icon — place it back (cancel removal)
            Toast.makeText(this, "Kept in \"${target.group.name}\"", Toast.LENGTH_SHORT).show()
            return
        }
        // Otherwise, dropping onto any other target (app, different group, empty) means remove from old group
        // If target is a different group, we will also add to that new group after removal
        if (target is MainItem.Group) {
            // Move to different group: remove from old, add to new
            prefsHelper.removeFromGroup(groupId, pkg)
            // After removal, the old group may have dissolved; fetch updated to get target still exists
            // Add to new group
            prefsHelper.addToGroup(target.group.id, pkg)
            Toast.makeText(this, getString(R.string.removed_from_group, pkg, target.group.name) + " → moved", Toast.LENGTH_SHORT).show()
        } else {
            // Place in available slot — just remove, becomes standalone
            handleRemoveFromGroup(groupId, pkg)
            return
        }
        refreshApps()
    }

    private fun handleRemoveFromGroup(groupId: String, packageName: String) {
        val groups = prefsHelper.getGroups()
        val group = groups.find { it.id == groupId } ?: return

        prefsHelper.removeFromGroup(groupId, packageName)

        val updatedGroups = prefsHelper.getGroups()
        val stillExists = updatedGroups.any { it.id == groupId }

        if (!stillExists) {
            Toast.makeText(this, getString(R.string.removed_from_group, packageName, group.name) + " • " + getString(R.string.ungrouped), Toast.LENGTH_SHORT).show()
            // If overlay was open for this group, close it — it shrank already, but ensure
            if (currentOpenGroup?.id == groupId) closeFolderOverlay()
        } else {
            Toast.makeText(this, getString(R.string.removed_from_group, packageName, group.name), Toast.LENGTH_SHORT).show()
        }
        refreshApps()
    }

    private fun showRemoveFromGroupDialog(display: SelectedAppDisplay, group: AppGroup) {
        AlertDialog.Builder(this)
            .setTitle(display.label.ifBlank { display.packageName })
            .setItems(
                arrayOf(
                    getString(R.string.remove_from_group),
                    getString(R.string.remove_from_launcher)
                )
            ) { _, which ->
                when (which) {
                    0 -> handleRemoveFromGroup(group.id, display.packageName)
                    1 -> removeFromLauncher(display)
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    /**
     * Manual removal of a stale/unavailable entry (long-press its greyed-out
     * tile). Only removes the entry from this launcher's selection and groups;
     * it never uninstalls the app from the device.
     */
    private fun showRemoveFromLauncherDialog(display: SelectedAppDisplay) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.remove_from_launcher))
            .setMessage(
                getString(
                    R.string.remove_from_launcher_message,
                    display.label.ifBlank { display.packageName }
                )
            )
            .setPositiveButton(getString(R.string.remove_from_launcher)) { _, _ ->
                removeFromLauncher(display)
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun removeFromLauncher(display: SelectedAppDisplay) {
        prefsHelper.removeFromLauncher(display.packageName)
        appRepository.invalidatePackage(display.packageName)
        if (currentOpenGroup != null &&
            prefsHelper.getGroups().none { it.id == currentOpenGroup?.id }
        ) {
            closeFolderOverlay()
        }
        Toast.makeText(
            this,
            getString(
                R.string.removed_from_launcher,
                display.label.ifBlank { display.packageName }
            ),
            Toast.LENGTH_SHORT
        ).show()
        refreshApps()
    }

    override fun onResume() {
        super.onResume()
        isResumed = true

        val reason = when {
            firstResume -> RefreshReason.STARTUP
            awaitingSettingsResult -> RefreshReason.SETTINGS_RETURN
            else -> RefreshReason.RESUME
        }
        firstResume = false
        awaitingSettingsResult = false

        val packagesChanged = packagesChangedFlag
        packagesChangedFlag = false
        requestRefresh(reason, packagesChanged = packagesChanged)
    }

    override fun onPause() {
        isResumed = false
        super.onPause()
    }

    override fun onDestroy() {
        isResumed = false
        if (packageReceiverRegistered) {
            try {
                unregisterReceiver(packageReceiver)
            } catch (e: Exception) {
                // already unregistered
            }
            packageReceiverRegistered = false
        }
        refreshExecutor?.shutdownNow()
        iconExecutor?.shutdownNow()
        refreshExecutor = null
        iconExecutor = null
        uiHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (folderOverlay.visibility == View.VISIBLE) {
            closeFolderOverlay()
            return
        }
        if (searchBar.visibility == View.VISIBLE) {
            closeSearch()
            return
        }
        super.onBackPressed()
    }

    private fun calculateSpanCount(): Int {
        val displayMetrics = resources.displayMetrics
        val screenWidthDp = displayMetrics.widthPixels / displayMetrics.density
        return when {
            screenWidthDp >= 600 -> 5
            screenWidthDp >= 400 -> 4
            else -> 3
        }
    }

    private fun calculateFolderSpanCount(): Int {
        val displayMetrics = resources.displayMetrics
        val screenWidthDp = displayMetrics.widthPixels / displayMetrics.density
        return when {
            screenWidthDp >= 600 -> 4
            else -> 3
        }
    }

    // ---- Loading / refresh ----

    /** Signature of everything the grid renders; used to skip no-op refreshes. */
    private fun currentSignature(): String =
        HomeState.selectionSignature(
            prefsHelper.getSelectedPackages(), prefsHelper.getGroups(),
            prefsHelper.getSortMode(), prefsHelper.getHomeOrder()
        )

    private fun signatureFor(selected: Set<String>, groups: List<AppGroup>): String =
        HomeState.selectionSignature(
            selected, groups, prefsHelper.getSortMode(), prefsHelper.getHomeOrder()
        )

    private fun postUi(action: () -> Unit) {
        uiHandler.post {
            if (!isFinishing && !isDestroyed) action()
        }
    }

    private fun setLoading(show: Boolean) {
        if (::loadingIndicator.isInitialized) loadingIndicator.isVisible = show
    }

    private fun refreshApps() {
        requestRefresh(RefreshReason.USER_ACTION)
    }

    /**
     * Ask for a refresh. [RefreshScheduler] suppresses no-op resumes and coalesces
     * requests that arrive while another refresh is already running, so rapid resumes
     * or repeated group edits never spawn overlapping PackageManager work.
     */
    private fun requestRefresh(reason: RefreshReason, packagesChanged: Boolean = false) {
        val token = refreshScheduler.request(reason, currentSignature(), packagesChanged) ?: return
        runRefresh(token)
    }

    /**
     * Runs on the UI thread. Metadata is queried only for the selected packages, off
     * the UI thread; names/tiles are painted as soon as metadata is known and icons are
     * streamed in afterwards, one at a time.
     */
    private fun runRefresh(token: Int) {
        val executor = refreshExecutor ?: return
        val selected = prefsHelper.getSelectedPackages()

        if (selected.isEmpty()) {
            // Genuine empty selection - no PackageManager work at all.
            showEmptyState()
            completeRefresh(token, signatureFor(selected, prefsHelper.getGroups()))
            return
        }

        // Groups whose members were deselected dissolve here, as before.
        var groups = prefsHelper.pruneGroupsOnSelectionChange(selected)
        var signature = signatureFor(selected, groups)

        setLoading(true)
        val cached = appRepository.readCachedMetadata()

        executor.execute {
            val availability = LinkedHashMap<String, AppAvailability>()
            for (pkg in selected) {
                // Per-package isolation: one package's failure (already mapped to
                // AppAvailability.unknown inside queryAvailability) must not stop
                // the remaining selected apps from being processed.
                availability[pkg] = try {
                    appRepository.queryAvailability(pkg)
                } catch (e: Exception) {
                    AppAvailability.unknown(pkg)
                }
            }

            // Stale-entry cleanup reuses exactly the availability results above —
            // no second package scan, no extra PackageManager queries. Only
            // conclusively-missing packages are removed; disabled apps and
            // transient query failures keep their entries. The first frame was
            // already painted from cache, so this never delays initial display.
            val confirmedMissing = StaleEntryCleanup.confirmedMissingPackages(availability.values)
            var effectiveSelected = selected
            if (confirmedMissing.isNotEmpty()) {
                effectiveSelected = prefsHelper.removePackagesFromSelection(confirmedMissing)
                for (pkg in confirmedMissing) appRepository.invalidatePackage(pkg)
                groups = prefsHelper.pruneGroupsOnSelectionChange(effectiveSelected)
                signature = signatureFor(effectiveSelected, groups)
            }

            try {
                appRepository.rememberAvailability(availability.values)
                appRepository.pruneMetadataCache(effectiveSelected)
            } catch (e: Exception) {
                // Cache problems must never break rendering.
            }

            val displays = PrefsHelper.applyCustomLabels(
                AppRepository.buildSelectedDisplays(
                    selectedPackages = effectiveSelected,
                    cachedMetadata = cached,
                    availability = availability,
                    iconLookup = { pkg -> appRepository.getCachedIcon(pkg) }
                ),
                prefsHelper.getCustomLabels()
            )
            val items = PrefsHelper.buildDisplayItems(
                displays, groups,
                prefsHelper.getSortMode(), prefsHelper.getLastLaunched(),
                prefsHelper.getHomeOrder()
            )
            val paintedSignature = signature
            val paintedGroups = groups

            postUi {
                val stillCurrent = currentSignature() == paintedSignature
                if (stillCurrent) {
                    if (effectiveSelected.isEmpty()) {
                        // Cleanup removed the last entry: genuine empty state.
                        showEmptyState()
                        if (currentOpenGroup != null) closeFolderOverlay()
                    } else {
                        showGrid(items)
                        updateOpenFolder(displays, paintedGroups)
                    }
                    setLoading(false)
                    loadIconsProgressively(displays)
                }
                // Outdated results are discarded (not painted) and only the newest
                // state is rendered by the coalesced follow-up refresh.
                completeRefresh(token, paintedSignature, stillCurrent)
            }
        }
    }

    private fun completeRefresh(token: Int, signature: String, painted: Boolean = true) {
        val followUp = refreshScheduler.complete(token, signature, painted)
        if (followUp != null) {
            runRefresh(followUp)
        } else if (!painted && refreshScheduler.isIdle() && currentSignature() != signature) {
            // The result was outdated and nothing was queued: refresh again.
            requestRefresh(RefreshReason.USER_ACTION)
        }
    }

    /**
     * Icons are loaded one at a time after names/availability are on screen, so tiles
     * appear instantly and each icon pops in as soon as it is ready. Icons already in
     * the LruCache are never re-loaded.
     */
    private fun loadIconsProgressively(displays: List<SelectedAppDisplay>) {
        val pending = displays.filter { it.icon == null && !it.isPlaceholder }
        if (pending.isEmpty()) return
        val executor = iconExecutor ?: return
        executor.execute {
            for (display in pending) {
                if (isDestroyed) break
                val icon = appRepository.loadIcon(display.packageName) ?: continue
                postUi { applyIcon(display.packageName, icon) }
            }
        }
    }

    private fun applyIcon(packageName: String, icon: Drawable) {
        adapter.setIcon(packageName, icon)
        folderContentAdapter.setIcon(packageName, icon)
    }

    private fun updateOpenFolder(displays: List<SelectedAppDisplay>, groups: List<AppGroup>) {
        val openGroup = currentOpenGroup ?: return
        val updatedGroup = groups.find { it.id == openGroup.id }
        if (updatedGroup == null) {
            closeFolderOverlay()
            return
        }
        val memberDisplays = updatedGroup.packageNames.mapNotNull { pkg -> displays.find { it.packageName == pkg } }
        currentOpenGroup = updatedGroup
        folderTitle.text = getString(R.string.group_contents_title, updatedGroup.name, memberDisplays.size)
        folderContentAdapter.submitList(memberDisplays, updatedGroup.id)
    }

    // ---- Package change tracking (no manifest receiver, zero permissions) ----

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val packageName = intent?.data?.schemeSpecificPart ?: return
            // Ignore everything unrelated to the selection: this keeps unrelated
            // installs/updates from triggering home-screen refresh storms. It
            // also deduplicates uninstall handling — once the entry is removed,
            // a repeat broadcast for the same package is ignored here.
            if (!prefsHelper.isSelected(packageName)) return
            val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            if (StaleEntryCleanup.isGenuineUninstall(intent.action, replacing)) {
                // Genuine uninstall while running: drop the stale entry (and
                // prune its group) immediately. An update/replacement
                // (EXTRA_REPLACING=true) falls through and keeps the selection.
                prefsHelper.removeFromLauncher(packageName)
            }
            appRepository.invalidatePackage(packageName)
            packagesChangedFlag = true
            if (isResumed) {
                requestRefresh(RefreshReason.PACKAGE_CHANGE, packagesChanged = true)
            }
        }
    }

    private fun registerPackageReceiver() {
        if (packageReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        try {
            ContextCompat.registerReceiver(
                this,
                packageReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            packageReceiverRegistered = true
        } catch (e: Exception) {
            packageReceiverRegistered = false
        }
    }

    /**
     * Only called when the selection really is empty - never as an interim state while
     * app information is still loading.
     */
    private fun showEmptyState() {
        allItems = emptyList()
        currentItems = emptyList()
        adapter.pruneIcons(emptySet())
        folderContentAdapter.pruneIcons(emptySet())
        noResultsText.visibility = View.GONE
        adapter.submitList(emptyList())
        setLoading(false)
        recyclerView.visibility = View.GONE
        emptyView.visibility = View.VISIBLE
        emptyText.text = getString(R.string.empty_state_message)
    }

    private fun showGrid(items: List<MainItem>) {
        emptyView.visibility = View.GONE
        recyclerView.visibility = View.VISIBLE
        allItems = items
        // Prune icon overrides against the FULL selection only. Search
        // filtering (applySearchFilter) must never prune: filtered-out
        // apps keep their icons so clearing the query restores real tiles.
        val liveSelection = items.flatMap { item ->
            when (item) {
                is MainItem.App -> listOf(item.display.packageName)
                is MainItem.Group -> item.group.packageNames
            }
        }.toSet()
        adapter.pruneIcons(liveSelection)
        folderContentAdapter.pruneIcons(liveSelection)
        applySearchFilter()
    }

    // ---- Home search (filters already-rendered items; no refresh, no PM work) ----

    private fun toggleSearch() {
        if (searchBar.visibility == View.VISIBLE) closeSearch() else openSearch()
    }

    private fun openSearch() {
        // Always start clean over the full list: never resurrect a previous
        // query (closing clears it, but restored view state must not either).
        if (searchEdit.text.isNotEmpty()) searchEdit.text.clear()
        searchBar.visibility = View.VISIBLE
        applySearchFilter()
        searchEdit.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(searchEdit, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun closeSearch() {
        // Clear the query and hide the bar, then re-apply: with the bar
        // hidden the effective query is empty, so this always restores the
        // full, unfiltered list regardless of any retained text.
        if (searchEdit.text.isNotEmpty()) searchEdit.text.clear()
        searchBar.visibility = View.GONE
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchEdit.windowToken, 0)
        searchEdit.clearFocus()
        applySearchFilter()
    }

    private fun applySearchFilter() {
        val query = if (::searchEdit.isInitialized) {
            HomeSearch.effectiveQuery(searchBar.visibility == View.VISIBLE, searchEdit.text.toString())
        } else ""
        val filtered = HomeSearch.filterItems(allItems, query)
        currentItems = filtered
        adapter.submitList(filtered)
        val noResults = query.isNotBlank() && filtered.isEmpty() && allItems.isNotEmpty()
        noResultsText.visibility = if (noResults) View.VISIBLE else View.GONE
        if (allItems.isNotEmpty()) {
            recyclerView.visibility = if (noResults) View.GONE else View.VISIBLE
        }
    }

    // ---- Folder overlay (open folder view) ----

    private fun openFolderOverlay(group: AppGroup, members: List<SelectedAppDisplay>, anchor: View) {
        folderOverlayGeneration++
        folderOverlay.animate().cancel()
        folderCardPanel.animate().cancel()
        currentOpenGroup = group
        anchorViewForAnimation = anchor
        folderTitle.text = getString(R.string.group_contents_title, group.name, members.size)
        folderContentAdapter.submitList(members, group.id)

        folderOverlay.visibility = View.VISIBLE
        folderOverlay.alpha = 0f
        folderCardPanel.alpha = 0f
        folderCardPanel.scaleX = 0.85f
        folderCardPanel.scaleY = 0.85f
        folderOverlay.alpha = 1f

        folderOverlay.post {
            val overlayLoc = IntArray(2)
            folderOverlay.getLocationOnScreen(overlayLoc)
            val anchorLoc = IntArray(2)
            anchor.getLocationOnScreen(anchorLoc)
            val anchorCenterX = anchorLoc[0] + anchor.width / 2 - overlayLoc[0]
            val anchorCenterY = anchorLoc[1] + anchor.height / 2 - overlayLoc[1]

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                val finalRadius = hypot(folderOverlay.width.toDouble(), folderOverlay.height.toDouble()).toFloat()
                val anim = ViewAnimationUtils.createCircularReveal(
                    folderOverlay,
                    anchorCenterX, anchorCenterY,
                    0f, finalRadius
                )
                anim.duration = 320
                anim.start()
            } else {
                folderOverlay.animate().alpha(1f).setDuration(200).start()
            }

            folderCardPanel.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(280)
                .start()
        }
    }

    private fun closeFolderOverlay() {
        if (folderOverlay.visibility != View.VISIBLE) return
        val generation = ++folderOverlayGeneration
        val anchor = anchorViewForAnimation
        if (anchor != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            val overlayLoc = IntArray(2)
            folderOverlay.getLocationOnScreen(overlayLoc)
            val anchorLoc = IntArray(2)
            anchor.getLocationOnScreen(anchorLoc)
            val anchorCenterX = anchorLoc[0] + anchor.width / 2 - overlayLoc[0]
            val anchorCenterY = anchorLoc[1] + anchor.height / 2 - overlayLoc[1]
            val startRadius = hypot(folderOverlay.width.toDouble(), folderOverlay.height.toDouble()).toFloat()
            val anim = ViewAnimationUtils.createCircularReveal(
                folderOverlay,
                anchorCenterX, anchorCenterY,
                startRadius, 0f
            )
            anim.duration = 260
            anim.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = finishClose()
                override fun onAnimationCancel(animation: Animator) = finishClose()
                private fun finishClose() {
                    // Only the latest close may hide the overlay; if it was
                    // reopened meanwhile, this stale animator must not touch it.
                    if (generation != folderOverlayGeneration) return
                    folderOverlay.visibility = View.GONE
                    folderOverlay.alpha = 1f
                    currentOpenGroup = null
                    anchorViewForAnimation = null
                }
            })
            anim.start()
            folderCardPanel.animate().alpha(0f).scaleX(0.85f).scaleY(0.85f).setDuration(220).start()
        } else {
            folderOverlay.animate().alpha(0f).setDuration(180).withEndAction {
                if (generation == folderOverlayGeneration) {
                    folderOverlay.visibility = View.GONE
                    folderOverlay.alpha = 1f
                    currentOpenGroup = null
                    anchorViewForAnimation = null
                }
            }.start()
        }
    }

    /** Long-press-and-release on an installed app tile (home or folder). */
    private fun openAppInfo(packageName: String) {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (e: Exception) {
            Toast.makeText(this, R.string.app_info_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchApp(display: SelectedAppDisplay) {
        if (display.isPlaceholder) {
            // Metadata is still loading - don't report a false "not installed".
            Toast.makeText(this, getString(R.string.app_loading), Toast.LENGTH_SHORT).show()
            return
        }
        if (!display.isAvailable || !display.launchable) {
            val msg = when {
                !display.isAvailable -> getString(R.string.app_unavailable, display.packageName)
                else -> getString(R.string.app_not_launchable, display.label)
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            return
        }
        // Prefer the intent resolved by the background refresh: no PackageManager call
        // on the UI thread in the common case.
        val intent = appRepository.getCachedLaunchIntent(display.packageName)
            ?: if (appRepository.hasResolvedLaunchIntent(display.packageName)) {
                null
            } else {
                appRepository.getLaunchIntent(display.packageName)
            }
        if (intent == null) {
            Toast.makeText(this, getString(R.string.app_no_intent, display.label), Toast.LENGTH_SHORT).show()
            return
        }
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            prefsHelper.recordLaunch(display.packageName)
        } catch (e: SecurityException) {
            Toast.makeText(this, getString(R.string.launch_security_error), Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.launch_failed, e.message), Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Edge drop on the home grid: move [dragged] to just before/after
     * [target] and persist that as the manual order. Reordering from any
     * sort mode switches to Manual, so the drag always visibly sticks.
     * Disabled while a search filter is active (the visible list is a
     * subset; inserting relative to it would be guesswork).
     */
    private fun handleReorder(dragged: MainItem, target: MainItem, before: Boolean) {
        val query = HomeSearch.effectiveQuery(
            searchBar.visibility == View.VISIBLE, searchEdit.text.toString()
        )
        if (query.isNotBlank()) {
            Toast.makeText(this, R.string.clear_search_to_reorder, Toast.LENGTH_SHORT).show()
            return
        }
        val ids = allItems.map { it.identifier() }
        val newOrder = HomeOrder.move(ids, dragged.identifier(), target.identifier(), before)
        if (newOrder == ids && prefsHelper.getSortMode() == SortMode.MANUAL) return
        prefsHelper.setHomeOrder(newOrder)
        if (prefsHelper.getSortMode() != SortMode.MANUAL) {
            prefsHelper.setSortMode(SortMode.MANUAL)
            Toast.makeText(this, R.string.manual_order_set, Toast.LENGTH_SHORT).show()
        }
        refreshApps()
    }

    private fun handleDrop(dragged: MainItem, target: MainItem) {
        when {
            dragged is MainItem.App && target is MainItem.App -> {
                createGroupFromTwoApps(dragged, target)
            }
            dragged is MainItem.App && target is MainItem.Group -> {
                if (dragged.display.packageName !in target.group.packageNames) {
                    prefsHelper.addToGroup(target.group.id, dragged.display.packageName)
                    Toast.makeText(this, getString(R.string.added_to_group, target.group.name), Toast.LENGTH_SHORT).show()
                    refreshApps()
                } else {
                    Toast.makeText(this, "Already in group", Toast.LENGTH_SHORT).show()
                }
            }
            dragged is MainItem.Group && target is MainItem.App -> {
                if (target.display.packageName !in dragged.group.packageNames) {
                    prefsHelper.addToGroup(dragged.group.id, target.display.packageName)
                    Toast.makeText(this, getString(R.string.added_to_group, dragged.group.name), Toast.LENGTH_SHORT).show()
                    refreshApps()
                }
            }
            dragged is MainItem.Group && target is MainItem.Group -> {
                if (dragged.group.id != target.group.id) {
                    prefsHelper.mergeGroups(target.group.id, dragged.group.id)
                    Toast.makeText(this, getString(R.string.group_merged, target.group.name), Toast.LENGTH_SHORT).show()
                    refreshApps()
                }
            }
        }
    }

    private fun createGroupFromTwoApps(a: MainItem.App, b: MainItem.App) {
        val members = listOf(a.display, b.display)
        val defaultName = PrefsHelper.generateGroupName(members, prefsHelper.getGroups().size + 1)
        showCreateGroupDialog(defaultName, members.map { it.packageName })
    }

    private fun showCreateGroupDialog(defaultName: String, packageNames: List<String>) {
        val edit = EditText(this).apply {
            hint = getString(R.string.group_hint)
            setText(defaultName)
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.create_group_title))
            .setMessage(getString(R.string.enter_group_name))
            .setView(edit)
            .setPositiveButton(getString(R.string.create)) { _, _ ->
                val name = edit.text.toString().trim().ifBlank { defaultName }
                prefsHelper.createGroup(name, packageNames)
                Toast.makeText(this, getString(R.string.group_created, name, packageNames.size), Toast.LENGTH_SHORT).show()
                refreshApps()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showGroupOptions(group: AppGroup) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.group_options_title, group.name))
            .setMessage(getString(R.string.group_options_message))
            .setItems(arrayOf(getString(R.string.rename), getString(R.string.delete), getString(R.string.ungroup))) { _, which ->
                when (which) {
                    0 -> showRenameDialog(group)
                    1, 2 -> {
                        prefsHelper.deleteGroup(group.id)
                        if (currentOpenGroup?.id == group.id) closeFolderOverlay()
                        Toast.makeText(this, getString(R.string.group_deleted), Toast.LENGTH_SHORT).show()
                        refreshApps()
                    }
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showRenameDialog(group: AppGroup) {
        val edit = EditText(this).apply {
            hint = getString(R.string.new_name_hint)
            setText(group.name)
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.rename_group_title))
            .setView(edit)
            .setPositiveButton(getString(R.string.ok)) { _, _ ->
                val newName = edit.text.toString().trim()
                if (newName.isNotBlank() && newName != group.name) {
                    prefsHelper.renameGroup(group.id, newName)
                    Toast.makeText(this, getString(R.string.group_renamed, newName), Toast.LENGTH_SHORT).show()
                    refreshApps()
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    /**
     * Display settings: grid columns (auto or fixed 3/4/5) and label
     * visibility. Applied immediately; persisted in SharedPreferences.
     * No refresh or PackageManager work involved.
     */
    private fun showDisplaySettingsDialog() {
        val columnOptions = listOf(
            0 to getString(R.string.columns_auto),
            3 to getString(R.string.columns_fixed, 3),
            4 to getString(R.string.columns_fixed, 4),
            5 to getString(R.string.columns_fixed, 5)
        )
        val radioGroup = RadioGroup(this)
        val current = prefsHelper.getGridColumns()
        columnOptions.forEachIndexed { index, (value, label) ->
            radioGroup.addView(RadioButton(this).apply {
                id = index
                text = label
                isChecked = value == current
            })
        }
        val labelsCheck = CheckBox(this).apply {
            text = getString(R.string.show_labels)
            isChecked = prefsHelper.getShowLabels()
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
            addView(radioGroup)
            addView(labelsCheck)
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.display_settings))
            .setView(container)
            .setPositiveButton(getString(R.string.ok)) { _, _ ->
                val chosen = columnOptions.getOrNull(radioGroup.checkedRadioButtonId)?.first ?: 0
                prefsHelper.setGridColumns(chosen)
                prefsHelper.setShowLabels(labelsCheck.isChecked)
                (recyclerView.layoutManager as? GridLayoutManager)?.spanCount =
                    PrefsHelper.resolveSpanCount(chosen, calculateSpanCount())
                adapter.showLabels = labelsCheck.isChecked
                folderContentAdapter.showLabels = labelsCheck.isChecked
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showSortDialog() {
        val options = listOf(
            SortMode.GROUPS_FIRST to getString(R.string.sort_groups_first),
            SortMode.ALPHABETICAL to getString(R.string.sort_alphabetical),
            SortMode.RECENT to getString(R.string.sort_recent),
            SortMode.MANUAL to getString(R.string.sort_manual)
        )
        val current = options.indexOfFirst { it.first == prefsHelper.getSortMode() }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.sort_title))
            .setSingleChoiceItems(options.map { it.second }.toTypedArray(), current) { dialog, which ->
                prefsHelper.setSortMode(options[which].first)
                dialog.dismiss()
                refreshApps()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showBackupDialog() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.backup_title))
            .setItems(
                arrayOf(
                    getString(R.string.backup_export),
                    getString(R.string.backup_import)
                )
            ) { _, which ->
                when (which) {
                    0 -> exportBackupLauncher.launch("hidden-launcher-backup.json")
                    1 -> importBackupLauncher.launch(arrayOf("application/json", "text/plain"))
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun writeBackup(uri: Uri) {
        val json = Backup.encode(prefsHelper.currentBackup())
        val executor = refreshExecutor ?: return
        executor.execute {
            val ok = try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                } != null
            } catch (e: Exception) {
                false
            }
            postUi {
                Toast.makeText(
                    this,
                    getString(if (ok) R.string.backup_exported else R.string.backup_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun readBackup(uri: Uri) {
        val executor = refreshExecutor ?: return
        executor.execute {
            val text = try {
                contentResolver.openInputStream(uri)?.use { input ->
                    // Backups are tiny; refuse anything absurd.
                    val bytes = input.readBytes()
                    if (bytes.size > 1_000_000) null else String(bytes, Charsets.UTF_8)
                }
            } catch (e: Exception) {
                null
            }
            val data = text?.let { Backup.decode(it) }
            postUi {
                if (data == null) {
                    Toast.makeText(this, R.string.backup_invalid, Toast.LENGTH_LONG).show()
                } else {
                    confirmImport(data)
                }
            }
        }
    }

    private fun confirmImport(data: Backup.Data) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.backup_import))
            .setMessage(
                getString(
                    R.string.backup_import_message,
                    data.selectedPackages.size, data.groups.size
                )
            )
            .setPositiveButton(getString(R.string.backup_import)) { _, _ ->
                prefsHelper.applyBackup(data)
                (recyclerView.layoutManager as? GridLayoutManager)?.spanCount =
                    PrefsHelper.resolveSpanCount(data.gridColumns, calculateSpanCount())
                adapter.showLabels = data.showLabels
                folderContentAdapter.showLabels = data.showLabels
                Toast.makeText(this, R.string.backup_imported, Toast.LENGTH_SHORT).show()
                refreshApps()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun openSettings() {
        awaitingSettingsResult = true
        val intent = Intent(this, AppPickerActivity::class.java)
        startActivity(intent)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_search -> {
                toggleSearch()
                true
            }
            R.id.action_backup -> {
                showBackupDialog()
                true
            }
            R.id.action_sort -> {
                showSortDialog()
                true
            }
            R.id.action_display -> {
                showDisplaySettingsDialog()
                true
            }
            R.id.action_settings -> {
                openSettings()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }
}
