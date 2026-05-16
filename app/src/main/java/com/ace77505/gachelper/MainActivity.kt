package com.ace77505.gachelper

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.MenuItem
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.core.view.MenuProvider
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

class MainActivity : AppCompatActivity() {
    private lateinit var recyclerView: RecyclerView
    private lateinit var toolbar: MaterialToolbar
    private val appItems = mutableListOf<AppItem>()
    private lateinit var adapter: AppAdapter

    private var showSystemApps = false
    private var reverseOrder = false
    private var sortMode = SortMode.UPDATE_TIME
    private var searchQuery = ""

    private val targetJsonPath = "/data/user/0/com.huawei.gameassistant/custom.json"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        toolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)

        recyclerView = findViewById(R.id.rvApps)
        adapter = AppAdapter(appItems) { onItemCheckedChanged(it) }
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter

        setupMenu()
        checkQueryAllPackagesPermission()
        requestRootAccess()
        loadAppsAndConfig()
    }

    private fun setupMenu() {
        addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: android.view.Menu, menuInflater: android.view.MenuInflater) {
                menuInflater.inflate(R.menu.main_menu, menu)
                configureSearch(menu.findItem(R.id.action_search))
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                when (menuItem.itemId) {
                    R.id.action_show_system -> {
                        menuItem.isChecked = !menuItem.isChecked
                        showSystemApps = menuItem.isChecked
                        sortAndDisplay()
                        return true
                    }
                    R.id.action_sort_update_time -> {
                        sortMode = SortMode.UPDATE_TIME
                        sortAndDisplay()
                        return true
                    }
                    R.id.action_sort_size -> {
                        sortMode = SortMode.SIZE
                        sortAndDisplay()
                        return true
                    }
                    R.id.action_reverse -> {
                        menuItem.isChecked = !menuItem.isChecked
                        reverseOrder = menuItem.isChecked
                        sortAndDisplay()
                        return true
                    }
                }
                return false
            }
        }, this, Lifecycle.State.RESUMED)
    }

    private fun configureSearch(searchItem: MenuItem) {
        val searchView = searchItem.actionView as SearchView
        searchView.queryHint = "搜索应用名称或包名"
        searchView.maxWidth = Int.MAX_VALUE

        searchItem.setOnActionExpandListener(object : MenuItem.OnActionExpandListener {
            override fun onMenuItemActionExpand(item: MenuItem): Boolean {
                toolbar.title = ""
                toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_clear_material)
                toolbar.setNavigationOnClickListener {
                    searchView.setQuery("", false)
                    searchView.clearFocus()
                    item.collapseActionView()
                }
                return true
            }

            override fun onMenuItemActionCollapse(item: MenuItem): Boolean {
                searchQuery = ""
                toolbar.setNavigationIcon(null)
                toolbar.setNavigationOnClickListener(null)
                toolbar.setTitle(R.string.app_name)
                sortAndDisplay()
                return true
            }
        })

        searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                searchQuery = query.orEmpty().trim()
                sortAndDisplay()
                return true
            }

            override fun onQueryTextChange(newText: String?): Boolean {
                searchQuery = newText.orEmpty().trim()
                sortAndDisplay()
                return true
            }
        })
    }

    private fun checkQueryAllPackagesPermission() {
        val apps = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
        if (apps.size < 5) {
            AlertDialog.Builder(this)
                .setTitle("需要权限")
                .setMessage("请在系统设置中允许“查看所有应用”，否则应用列表可能不完整。")
                .setPositiveButton("去设置") { _, _ ->
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS))
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun requestRootAccess() {
        try {
            val process = Runtime.getRuntime().exec("su -c id")
            val code = process.waitFor()
            if (code == 0) Toast.makeText(this, "Root 权限已获取", Toast.LENGTH_SHORT).show()
            else Toast.makeText(this, "Root 权限获取失败", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, "当前设备不支持 Root", Toast.LENGTH_LONG).show()
        }
    }

    private fun loadAppsAndConfig() {
        val selected = loadSelectedPackages()
        val pm = packageManager
        pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { it.packageName != "android" }
            .forEach { ai ->
                appItems.add(
                    AppItem(
                        name = pm.getApplicationLabel(ai).toString(),
                        packageName = ai.packageName,
                        icon = pm.getApplicationIcon(ai),
                        isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                        updateTime = runCatching { pm.getPackageInfo(ai.packageName, 0).lastUpdateTime }.getOrDefault(0L),
                        size = File(ai.sourceDir).length(),
                        checked = selected.contains(ai.packageName)
                    )
                )
            }
        sortAndDisplay()
    }

    private fun sortAndDisplay() {
        val keyword = searchQuery.lowercase()
        val filtered = appItems
            .asSequence()
            .filter { showSystemApps || !it.isSystem }
            .filter {
                keyword.isBlank() ||
                    it.name.lowercase().contains(keyword) ||
                    it.packageName.lowercase().contains(keyword)
            }
            .toMutableList()

        val comparator = when (sortMode) {
            SortMode.UPDATE_TIME -> compareByDescending<AppItem> { it.updateTime }
            SortMode.SIZE -> compareByDescending<AppItem> { it.size }
        }
        filtered.sortWith(compareByDescending<AppItem> { it.checked }.then(comparator))
        if (reverseOrder) filtered.reverse()
        adapter.submit(filtered)
    }

    private fun onItemCheckedChanged(item: AppItem) {
        appItems.find { it.packageName == item.packageName }?.checked = item.checked
        saveSelectedPackages()
        sortAndDisplay()
    }

    private fun loadSelectedPackages(): Set<String> {
        val content = readOrInitTargetJson() ?: return emptySet()
        if (content.isBlank()) return emptySet()
        return try {
            val arr = JSONArray(content)
            buildSet {
                for (i in 0 until arr.length()) {
                    add(arr.getJSONObject(i).optString("packageName"))
                }
            }
        } catch (_: Exception) {
            emptySet()
        }
    }

    private fun saveSelectedPackages() {
        val arr = JSONArray()
        appItems.filter { it.checked }.forEach {
            val obj = JSONObject()
            obj.put("packageName", it.packageName)
            obj.put("name", it.name)
            arr.put(obj)
        }
        writeByRoot(arr.toString(2))
    }

    private fun readOrInitTargetJson(): String? {
        val createCmd = "sh -c 'if [ ! -f $targetJsonPath ]; then touch $targetJsonPath; chmod 0777 $targetJsonPath; fi'"
        runCatching { Runtime.getRuntime().exec(arrayOf("su", "-c", createCmd)).waitFor() }
        val readResult = runCatching { Runtime.getRuntime().exec(arrayOf("su", "-c", "cat $targetJsonPath")) }.getOrNull()
            ?: return null
        val text = readResult.inputStream.bufferedReader().readText()
        if (text.isBlank()) {
            writeByRoot("[]")
            return "[]"
        }
        return text
    }

    private fun writeByRoot(content: String) {
        val safe = content.replace("'", "'\\''")
        val cmd = "printf '%s' '$safe' > $targetJsonPath && chmod 0777 $targetJsonPath"
        try {
            Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor()
        } catch (_: IOException) {
            Toast.makeText(this, "写入失败", Toast.LENGTH_SHORT).show()
        }
    }
}

enum class SortMode { UPDATE_TIME, SIZE }

data class AppItem(
    val name: String,
    val packageName: String,
    val icon: android.graphics.drawable.Drawable,
    val isSystem: Boolean,
    val updateTime: Long,
    val size: Long,
    var checked: Boolean
)

class AppAdapter(
    private var items: List<AppItem>,
    private val onCheckedChanged: (AppItem) -> Unit
) : RecyclerView.Adapter<AppViewHolder>() {
    override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): AppViewHolder {
        val view = android.view.LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false)
        return AppViewHolder(view)
    }

    override fun onBindViewHolder(holder: AppViewHolder, position: Int) = holder.bind(items[position], onCheckedChanged)

    override fun getItemCount(): Int = items.size

    fun submit(newItems: List<AppItem>) {
        items = newItems
        notifyDataSetChanged()
    }
}

class AppViewHolder(view: android.view.View) : RecyclerView.ViewHolder(view) {
    private val ivIcon = view.findViewById<android.widget.ImageView>(R.id.ivIcon)
    private val tvName = view.findViewById<android.widget.TextView>(R.id.tvName)
    private val tvPkg = view.findViewById<android.widget.TextView>(R.id.tvPkg)
    private val cbChecked = view.findViewById<android.widget.CheckBox>(R.id.cbChecked)

    fun bind(item: AppItem, onCheckedChanged: (AppItem) -> Unit) {
        ivIcon.setImageDrawable(item.icon)
        tvName.text = item.name
        tvPkg.text = item.packageName
        cbChecked.setOnCheckedChangeListener(null)
        cbChecked.isChecked = item.checked
        cbChecked.setOnCheckedChangeListener { _, checked ->
            item.checked = checked
            onCheckedChanged(item)
        }
    }
}
