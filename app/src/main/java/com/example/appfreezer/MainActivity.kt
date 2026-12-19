package com.example.appfreezer

import android.app.Activity
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

// Yeh class Shizuku ke through shell process mein chalti hai (pm commands ke liye).
class UserService : IUserService.Stub() {
    override fun destroy() {
        System.exit(0)
    }

    override fun exec(command: String?): String {
        val p = Runtime.getRuntime().exec(arrayOf("sh", "-c", command ?: ""))
        val out = p.inputStream.bufferedReader().readText()
        val err = p.errorStream.bufferedReader().readText()
        p.waitFor()
        return out + err
    }
}

class MainActivity : Activity() {

    data class AppItem(val label: String, val pkg: String, val frozen: Boolean)

    private val all = mutableListOf<AppItem>()
    private val shown = mutableListOf<AppItem>()
    private var query = ""
    private var service: IUserService? = null
    private val reqCode = 1001

    private lateinit var adapter: BaseAdapter
    private lateinit var status: TextView

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = IUserService.Stub.asInterface(binder)
            refreshState()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
            refreshState()
        }
    }

    private val binderListener = Shizuku.OnBinderReceivedListener {
        bindService()
        refreshState()
    }
    private val deadListener = Shizuku.OnBinderDeadListener {
        service = null
        refreshState()
    }
    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ ->
        bindService()
        refreshState()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    private fun hasPermission(): Boolean =
        try {
            Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (e: Exception) {
            false
        }

    private fun bindService() {
        if (service != null || !hasPermission()) return
        val args = Shizuku.UserServiceArgs(ComponentName(packageName, UserService::class.java.name))
            .processNameSuffix("freezer")
            .daemon(false)
            .version(1)
        Shizuku.bindUserService(args, conn)
    }

    private fun refreshState() = runOnUiThread {
        status.text = when {
            !Shizuku.pingBinder() -> "Shizuku chalu nahi hai. Shizuku app kholo aur start karo."
            !hasPermission() -> "Permission chahiye. Neeche wala button dabao."
            service == null -> "Connect ho raha hai..."
            else -> "Ready. Kisi app ke saamne Freeze dabao."
        }
    }

    private fun askPermission() {
        if (!Shizuku.pingBinder()) {
            toast("Pehle Shizuku app start karo")
            return
        }
        if (hasPermission()) {
            bindService()
            return
        }
        if (Shizuku.shouldShowRequestPermissionRationale()) {
            toast("Permission block hai. Shizuku app mein is app ko allow karo.")
            return
        }
        Shizuku.requestPermission(reqCode)
    }

    private fun toggle(item: AppItem) {
        val s = service
        if (s == null) {
            toast("Pehle Shizuku permission do")
            return
        }
        val cmd = if (item.frozen) "pm enable ${item.pkg}" else "pm disable-user --user 0 ${item.pkg}"
        Thread {
            val out = try {
                s.exec(cmd)
            } catch (e: Exception) {
                e.message ?: "Error"
            }
            runOnUiThread {
                toast(out.trim().take(120))
                loadApps()
            }
        }.start()
    }

    private fun applyFilter() {
        shown.clear()
        shown.addAll(all.filter {
            query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true)
        })
        adapter.notifyDataSetChanged()
    }

    private fun loadApps() {
        Thread {
            val pm = packageManager
            val items = pm.getInstalledApplications(0)
                .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != packageName }
                .map { AppItem(pm.getApplicationLabel(it).toString(), it.packageName, !it.enabled) }
                .sortedWith(compareByDescending<AppItem> { it.frozen }.thenBy { it.label.lowercase() })
            runOnUiThread {
                all.clear()
                all.addAll(items)
                applyFilter()
            }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), 0)
            fitsSystemWindows = true
        }
        status = TextView(this).apply {
            textSize = 14f
            setPadding(0, 0, 0, dp(8))
        }
        val grant = Button(this).apply {
            text = "Shizuku permission do"
            setOnClickListener { askPermission() }
        }
        val search = EditText(this).apply {
            hint = "App dhundo"
            setSingleLine()
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString() ?: ""
                    applyFilter()
                }
            })
        }
        val list = ListView(this)

        adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(i: Int) = shown[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, convertView: View?, parent: ViewGroup?): View {
                val ctx = this@MainActivity
                val item = shown[i]
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(8), 0, dp(8))
                }
                val icon = ImageView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                    try {
                        setImageDrawable(packageManager.getApplicationIcon(item.pkg))
                    } catch (e: Exception) {
                    }
                }
                val texts = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(12)
                    }
                }
                texts.addView(TextView(ctx).apply {
                    text = item.label
                    textSize = 16f
                })
                texts.addView(TextView(ctx).apply {
                    text = if (item.frozen) "Frozen" else "Active"
                    textSize = 12f
                })
                val btn = Button(ctx).apply {
                    text = if (item.frozen) "Unfreeze" else "Freeze"
                    isFocusable = false
                    setOnClickListener { toggle(item) }
                }
                row.addView(icon)
                row.addView(texts)
                row.addView(btn)
                return row
            }
        }
        list.adapter = adapter

        root.addView(status)
        root.addView(grant)
        root.addView(search)
        root.addView(list)
        setContentView(root)

        Shizuku.addBinderReceivedListenerSticky(binderListener)
        Shizuku.addBinderDeadListener(deadListener)
        Shizuku.addRequestPermissionResultListener(permListener)

        refreshState()
        loadApps()
    }

    override fun onResume() {
        super.onResume()
        bindService()
        refreshState()
        loadApps()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeBinderDeadListener(deadListener)
        Shizuku.removeRequestPermissionResultListener(permListener)
        super.onDestroy()
    }
}
