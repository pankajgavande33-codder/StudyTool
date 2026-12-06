package com.example.studyfocus

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.studyfocus.databinding.ActivityAppPickerBinding
import com.example.studyfocus.databinding.ItemAppPickerBinding

class AppPickerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppPickerBinding
    private val selected = HashSet<String>()

    data class AppItem(
        val label: String,
        val packageName: String,
        val icon: Drawable
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        selected.addAll(Prefs.getBlockedApps(this))

        binding.recyclerApps.layoutManager = LinearLayoutManager(this)
        binding.btnDone.setOnClickListener {
            saveSelection()
            finish()
        }

        loadApps()
    }

    override fun onPause() {
        super.onPause()
        saveSelection()
    }

    private fun saveSelection() {
        Prefs.setBlockedApps(this, selected)
    }

    /** Loads installed apps (the ones with a launcher icon) on a background thread. */
    private fun loadApps() {
        binding.progressBar.visibility = View.VISIBLE
        val ownPackage = packageName
        val selectedSnapshot = HashSet(selected)

        Thread {
            val pm = packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolveInfos = pm.queryIntentActivities(launcherIntent, 0)

            val items = resolveInfos
                .filter { it.activityInfo.packageName != ownPackage }
                .distinctBy { it.activityInfo.packageName }
                .map {
                    AppItem(
                        it.loadLabel(pm).toString(),
                        it.activityInfo.packageName,
                        it.loadIcon(pm)
                    )
                }
                .sortedWith(
                    compareBy<AppItem>(
                        { !selectedSnapshot.contains(it.packageName) },
                        { it.label.lowercase() }
                    )
                )

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.recyclerApps.adapter = AppAdapter(items, selected) { saveSelection() }
                binding.progressBar.visibility = View.GONE
            }
        }.start()
    }

    // ---------------------------------------------------------------------
    // Adapter
    // ---------------------------------------------------------------------

    class AppAdapter(
        private val apps: List<AppItem>,
        private val selected: MutableSet<String>,
        private val onChanged: () -> Unit
    ) : RecyclerView.Adapter<AppAdapter.ViewHolder>() {

        class ViewHolder(val binding: ItemAppPickerBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val itemBinding = ItemAppPickerBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return ViewHolder(itemBinding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val app = apps[position]
            holder.binding.ivAppIcon.setImageDrawable(app.icon)
            holder.binding.tvAppName.text = app.label
            holder.binding.tvAppPackage.text = app.packageName
            holder.binding.cbApp.isChecked = selected.contains(app.packageName)

            holder.binding.root.setOnClickListener {
                val nowChecked = !selected.contains(app.packageName)
                if (nowChecked) {
                    selected.add(app.packageName)
                } else {
                    selected.remove(app.packageName)
                }
                holder.binding.cbApp.isChecked = nowChecked
                onChanged()
            }
        }

        override fun getItemCount(): Int = apps.size
    }
}
