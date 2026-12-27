package com.hidden.launcher

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Menu
import android.view.MenuItem
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Settings / app selection screen.
 * Lists all launchable installed apps with checkboxes.
 * Allows selecting/deselecting and persists via SharedPreferences.
 */
class AppPickerActivity : AppCompatActivity() {

    private lateinit var prefsHelper: PrefsHelper
    private lateinit var appRepository: AppRepository

    private lateinit var recyclerView: RecyclerView
    private lateinit var searchEdit: EditText
    private lateinit var saveButton: Button
    private lateinit var countText: TextView
    private lateinit var toolbar: Toolbar

    private lateinit var adapter: PickerAdapter

    private var allApps: List<AppInfo> = emptyList()
    private var filteredApps: List<AppInfo> = emptyList()
    private var selectedSet: MutableSet<String> = mutableSetOf()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_picker)

        prefsHelper = PrefsHelper(this)
        appRepository = AppRepository.create(this)

        toolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.settings_title)

        recyclerView = findViewById(R.id.recyclerView)
        searchEdit = findViewById(R.id.searchEdit)
        saveButton = findViewById(R.id.saveButton)
        countText = findViewById(R.id.countText)

        selectedSet = prefsHelper.getSelectedPackages().toMutableSet()

        adapter = PickerAdapter(
            onCheckedChanged = { pkg, isChecked ->
                if (isChecked) selectedSet.add(pkg) else selectedSet.remove(pkg)
                updateCount()
            },
            onAppLongClicked = { app -> showAppOptions(app) }
        )
        adapter.customLabels = prefsHelper.getCustomLabels()

        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter

        saveButton.setOnClickListener { saveAndFinish() }

        searchEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterApps(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        // Long-press hint: toolbar long press not needed
        loadApps()
        updateCount()
    }

    /**
     * Long-press an app in the picker: rename its tile label (this launcher
     * only), reset a custom label, or open Android's App info screen.
     */
    private fun showAppOptions(app: AppInfo) {
        val hasCustom = !prefsHelper.getCustomLabels()[app.packageName].isNullOrBlank()
        val options = mutableListOf(getString(R.string.rename_label))
        if (hasCustom) options.add(getString(R.string.reset_label))
        options.add(getString(R.string.app_info))
        AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    getString(R.string.rename_label) -> showRenameLabelDialog(app)
                    getString(R.string.reset_label) -> {
                        prefsHelper.setCustomLabel(app.packageName, null)
                        refreshCustomLabels()
                    }
                    else -> openAppInfo(app)
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showRenameLabelDialog(app: AppInfo) {
        val current = prefsHelper.getCustomLabels()[app.packageName] ?: app.label
        val edit = EditText(this).apply {
            hint = getString(R.string.rename_label_hint)
            setText(current)
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.rename_label))
            .setMessage(getString(R.string.rename_label_message, app.label))
            .setView(edit)
            .setPositiveButton(getString(R.string.ok)) { _, _ ->
                // Saving the app's own name (or blank) clears the override.
                val value = edit.text.toString().trim()
                prefsHelper.setCustomLabel(
                    app.packageName,
                    if (value.isBlank() || value == app.label) null else value
                )
                refreshCustomLabels()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun refreshCustomLabels() {
        adapter.customLabels = prefsHelper.getCustomLabels()
        adapter.submitList(filteredApps, selectedSet)
    }

    private fun openAppInfo(app: AppInfo) {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + app.packageName)
                )
            )
        } catch (e: Exception) {
            Toast.makeText(this, R.string.app_info_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadApps() {
        // Show loading state
        countText.text = getString(R.string.loading)

        Thread {
            val apps = try {
                appRepository.getLaunchableApps()
            } catch (e: Exception) {
                emptyList()
            }

            runOnUiThread {
                allApps = apps
                filteredApps = apps
                adapter.submitList(filteredApps, selectedSet)
                updateCount()
                if (apps.isEmpty()) {
                    Toast.makeText(this, getString(R.string.no_apps_found), Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun filterApps(query: String) {
        filteredApps = if (query.isBlank()) {
            allApps
        } else {
            val q = query.lowercase().trim()
            allApps.filter {
                it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
        adapter.submitList(filteredApps, selectedSet)
        updateCount()
    }

    private fun updateCount() {
        val total = allApps.size
        val filtered = filteredApps.size
        val selected = selectedSet.size
        countText.text = getString(R.string.selection_count, selected, total, filtered)
    }

    private fun saveAndFinish() {
        prefsHelper.setSelectedPackages(selectedSet)
        // Remember labels of the newly selected apps so the home screen can paint real
        // names on its very first frame after returning from settings.
        appRepository.rememberLabels(allApps.filter { it.packageName in selectedSet })
        Toast.makeText(this, getString(R.string.selection_saved, selectedSet.size), Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_picker, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }
            R.id.action_save -> {
                saveAndFinish()
                true
            }
            R.id.action_clear -> {
                selectedSet.clear()
                adapter.submitList(filteredApps, selectedSet)
                updateCount()
                true
            }
            R.id.action_select_all_filtered -> {
                // Select all currently filtered
                filteredApps.forEach { selectedSet.add(it.packageName) }
                adapter.submitList(filteredApps, selectedSet)
                updateCount()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }
}
