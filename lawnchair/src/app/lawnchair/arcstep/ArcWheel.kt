/*
 * Copyright 2026 Arcstep contributors
 * Licensed under the Apache License, Version 2.0.
 */
package app.lawnchair.arcstep

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Process
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.text.TextPaint
import android.text.TextWatcher
import android.text.Editable
import android.text.TextUtils
import app.lawnchair.preferences2.PreferenceManager2
import com.android.launcher3.Launcher
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.views.BaseDragLayer
import com.patrykmichalik.opto.core.firstBlocking
import java.text.Collator

/** Radial direct-launch overlay over Lawnchair's actual workspace, not a separate Activity. */
class ArcWheel private constructor(
    private val launcher: Launcher,
    private val screenX: Float,
    private val screenY: Float,
) : View(launcher) {
    private val prefs = launcher.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val dst = RectF()
    private val loc = IntArray(2)
    private val accent = if (Build.VERSION.SDK_INT >= 31) {
        context.getColor(android.R.color.system_accent1_200)
    } else 0xff80e6c7.toInt()
    private var anchor = Pt(0f, 0f)
    private var finger = anchor
    private var branch = anchor
    private var hovered = -1
    private var leaf = -1
    private var category: String? = null
    private var top = emptyList<Pt>()
    private var leaves = emptyList<Pt>()
    private var children = emptyList<AppInfo>()
    private val ordered by lazy(LazyThreadSafetyMode.NONE) {
        val overrides = prefs.all
        val categories = HashMap<String, Int>()
        val collator = Collator.getInstance()
        currentApps().sortedWith { a, b -> collator.compare(a.title.toString(), b.title.toString()) }
            .groupBy { info ->
                val pkg = info.componentName!!.packageName
                val kind = categories.getOrPut(pkg) {
                    runCatching { launcher.packageManager.getApplicationInfo(pkg, 0).category }.getOrDefault(-1)
                }
                Groups.choose(pkg, kind, overrides["group:$pkg"] as? String)
            }
    }
    private val pinned by lazy(LazyThreadSafetyMode.NONE) {
        val byPackage = currentApps().associateBy { it.componentName!!.packageName }
        pinnedKeys(prefs).mapNotNull { pkg -> byPackage[pkg]?.let { "$PIN$pkg" to it } }.toMap()
    }
    private val slots by lazy(LazyThreadSafetyMode.NONE) {
        val groupOrder = (prefs.getString("order", null)?.split("|").orEmpty() + Groups.stock)
            .filter { it in Groups.stock }.distinct()
        pinned.keys.toList() + groupOrder.filter { !ordered[it].isNullOrEmpty() } + OPTIONS
    }
    private val branchTask = Runnable {
        val selected = slots.getOrNull(hovered)
        if (parent != null && category == null && selected != null && selected != OPTIONS && selected !in pinned) {
            unfold(selected)
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    private fun dp(n: Float) = n * resources.displayMetrics.density
    private fun radius() = dp(119f).coerceAtMost(minOf(width, height) * .34f)
    private val personalApps by lazy(LazyThreadSafetyMode.NONE) { visiblePersonalApps(launcher) }
    private fun currentApps() = personalApps
    private fun pulse() {
        if (prefs.getBoolean("haptic", true)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }
    private fun cancelBranch() {
        removeCallbacks(branchTask)
        category = null
        hovered = -1
        leaf = -1
        leaves = emptyList()
        children = emptyList()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        getLocationOnScreen(loc)
        anchor = Pt(screenX - loc[0], screenY - loc[1])
        finger = anchor
        top = Radial.points(anchor, w.toFloat(), h.toFloat(), slots.size, radius(), dp(27f))
        cancelBranch()
    }

    private fun unfold(name: String) {
        removeCallbacks(branchTask)
        category = name
        branch = finger
        children = ordered[name].orEmpty().take(MAX_APPS)
        val extra = if (ordered[name].orEmpty().size > MAX_APPS) 1 else 0
        leaves = Radial.points(branch, width.toFloat(), height.toFloat(), children.size + extra, radius() * .94f, dp(24f))
        leaf = -1
        pulse()
        invalidate()
    }

    fun updatePointer(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (parent == null) return false
        if (action == MotionEvent.ACTION_CANCEL || event.pointerCount > 1 || action == MotionEvent.ACTION_DOWN) {
            close()
            return false
        }
        // The Workspace still owns this event stream; use normalized screen coordinates.
        finger = Pt(event.rawX - loc[0], event.rawY - loc[1])
        if (action == MotionEvent.ACTION_MOVE) {
            if (category != null) {
                if (anchor.dist(finger) <= dp(22f)) {
                    cancelBranch()
                } else {
                    val next = Radial.pick(branch, finger, leaves, dp(23f), radius() * 1.6f)
                    if (next >= 0 && next != leaf) pulse()
                    leaf = next
                }
            } else {
                val selected = Radial.pick(anchor, finger, top, dp(26f), radius() * 1.65f)
                if (selected != hovered) {
                    hovered = selected
                    removeCallbacks(branchTask)
                    if (selected >= 0) {
                        pulse()
                        if (slots[selected] != OPTIONS && slots[selected] !in pinned) postDelayed(branchTask, 165)
                    }
                }
                if (selected >= 0 && slots[selected] != OPTIONS && slots[selected] !in pinned && top[selected].dist(finger) < dp(15f)) {
                    unfold(slots[selected])
                }
            }
            invalidate()
        }
        if (action == MotionEvent.ACTION_UP) {
            val released = finger
            val selectedGroup = category
            val finalSlot = slots.getOrNull(Radial.pick(anchor, released, top, dp(26f), radius() * 1.65f))
            val finalLeaf = Radial.pick(branch, released, leaves, dp(23f), radius() * 1.6f)
            val app = children.getOrNull(finalLeaf)
            val more = selectedGroup != null &&
                (finalLeaf == children.size && leaves.size > children.size || branch.dist(released) < dp(24f))
            val cancelled = Radial.cancel(anchor, released, dp(22f), width.toFloat(), height.toFloat())
            close()
            if (!cancelled) {
                when {
                    app != null -> launch(app)
                    more -> showGroup(selectedGroup!!)
                    selectedGroup == null && finalSlot == OPTIONS -> launcher.showDefaultOptions(anchor.x, anchor.y)
                    selectedGroup == null && finalSlot != null && finalSlot in pinned -> launch(pinned.getValue(finalSlot))
                    selectedGroup == null && finalSlot != null -> showGroup(finalSlot)
                }
            }
            return false
        }
        return true
    }

    private fun launch(app: AppInfo) {
        app.intent?.let { launcher.startActivitySafely(null, it, app) }
    }

    private fun close() {
        removeCallbacks(branchTask)
        (parent as? ViewGroup)?.removeView(this)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(branchTask)
        super.onDetachedFromWindow()
    }

    private fun showGroup(name: String) {
        val apps = ordered[name].orEmpty()
        AlertDialog.Builder(launcher)
            .setTitle(name)
            .setItems(apps.map { it.title }.toTypedArray()) { _, index -> launch(apps[index]) }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun circle(c: Canvas, p: Pt, radius: Float, color: Int) {
        paint.color = color
        c.drawCircle(p.x, p.y, radius, paint)
    }

    private fun caption(c: Canvas, label: CharSequence, p: Pt, size: Float, max: Float, color: Int) {
        text.color = color
        text.textSize = dp(size)
        val short = TextUtils.ellipsize(label, text, max, TextUtils.TruncateAt.END)
        c.drawText(short, 0, short.length, p.x - text.measureText(short, 0, short.length) * .5f, p.y, text)
    }

    private fun line(c: Canvas, from: Pt, to: Pt, selected: Boolean) {
        paint.color = if (selected) accent else 0x7893b4ae
        paint.strokeWidth = dp(if (selected) 2.5f else 1f)
        paint.strokeCap = Paint.Cap.ROUND
        c.drawLine(from.x, from.y, to.x, to.y, paint)
    }

    private fun node(c: Canvas, p: Pt, r: Float, title: String, selected: Boolean, app: AppInfo? = null) {
        circle(c, p, r + dp(1.8f), if (selected) accent else 0xff54736e.toInt())
        circle(c, p, r, if (selected) 0xff2d4d46.toInt() else 0xff203330.toInt())
        val bmp = app?.bitmap?.icon
        if (bmp != null && !bmp.isRecycled) {
            val b = r * .72f
            dst.set(p.x - b, p.y - b, p.x + b, p.y + b)
            paint.color = Color.WHITE
            c.drawBitmap(bmp, null, dst, paint)
        } else {
            val glyph = if (title == OPTIONS) "⚙" else GLYPHS[title] ?: title.take(1)
            caption(c, glyph, Pt(p.x, p.y + dp(6f)), 19f, dp(31f), accent)
        }
        if (selected || category == null) {
            val pad = dp(32f).coerceAtMost(width / 2f)
            caption(c, title, Pt(p.x.coerceIn(pad, width - pad), (p.y + r + dp(12f)).coerceAtMost(height - dp(4f))), 10f, dp(61f), Color.WHITE)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(0xe9111f1e.toInt())
        val group = category
        top.forEachIndexed { index, point ->
            if (group == null || index == hovered) {
                val selected = index == hovered
                line(canvas, anchor, point, selected)
                val app = pinned[slots[index]]
                node(canvas, point, dp(19f), app?.title?.toString() ?: slots[index], selected, app)
            }
        }
        circle(canvas, anchor, dp(12f), 0xff39615a.toInt())
        caption(canvas, "×", Pt(anchor.x, anchor.y + dp(5f)), 15f, dp(20f), Color.WHITE)
        if (group != null) {
            leaves.forEachIndexed { index, point ->
                val app = children.getOrNull(index)
                line(canvas, branch, point, index == leaf)
                node(canvas, point, dp(17f), app?.title?.toString() ?: "Ещё", index == leaf, app)
            }
            circle(canvas, branch, dp(5f), accent)
        }
        val label = children.getOrNull(leaf)?.title ?: if (leaf >= 0) "Показать все" else group ?: "Проведи к иконке"
        val hintY = if (anchor.y > height * .5f) dp(42f) else height - dp(37f)
        caption(canvas, label, Pt(width * .5f, hintY), 15f, width * .82f, Color.WHITE)
    }

    companion object {
        private const val PREFS = "arcstep_wheel"
        private const val OPTIONS = "Экран"
        private const val PIN = "pin:"
        private const val MAX_PINS = 2
        private fun pinnedKeys(prefs: android.content.SharedPreferences) =
            prefs.getString("pins", null)?.split("|").orEmpty().filter { it.isNotBlank() }.distinct().take(MAX_PINS)
        private const val MAX_APPS = 6
        private val GLYPHS = mapOf("Игры" to "✦", "Общение" to "◉", "Фото и видео" to "▣",
            "Музыка" to "♫", "Инструменты" to "⚒", "Навигация" to "↗", "Новости" to "≡",
            "Финансы" to "₴", Groups.OTHER to "…", "Ещё" to "…")

        @JvmStatic
        fun open(launcher: Launcher, screenX: Float, screenY: Float): ArcWheel? {
            val prefs = launcher.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val a11y = launcher.getSystemService(AccessibilityManager::class.java)
            val layer = launcher.dragLayer
            if (!prefs.getBoolean("enabled", true) || a11y?.isTouchExplorationEnabled == true ||
                layer.width == 0 || layer.height == 0) return null
            dismiss(launcher)
            val wheel = ArcWheel(launcher, screenX, screenY)
            val lp = BaseDragLayer.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            layer.addView(wheel, lp)
            return wheel
        }

        @JvmStatic
        fun dismiss(launcher: Launcher) {
            val layer = launcher.dragLayer ?: return
            for (i in layer.childCount - 1 downTo 0) {
                (layer.getChildAt(i) as? ArcWheel)?.close()
            }
        }

        @JvmStatic
        fun settings(launcher: Launcher) {
            val prefs = launcher.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val options = arrayOf("Круговое меню", "Вибрация", "Категории и быстрые приложения", "Порядок категорий", "Выбрать главный экран")
            AlertDialog.Builder(launcher)
                .setTitle("Меню Arcstep")
                .setItems(options) { _, index ->
                    when (index) {
                        0, 1 -> {
                            val key = if (index == 0) "enabled" else "haptic"
                            AlertDialog.Builder(launcher).setTitle(options[index])
                                .setSingleChoiceItems(arrayOf("Включено", "Выключено"), if (prefs.getBoolean(key, true)) 0 else 1) { dialog, n ->
                                    prefs.edit().putBoolean(key, n == 0).apply()
                                    dialog.dismiss()
                                }.setNegativeButton("Отмена", null).show()
                        }
                        2 -> editCategories(launcher)
                        3 -> editOrder(launcher)
                        4 -> launcher.startActivity(android.content.Intent(android.provider.Settings.ACTION_HOME_SETTINGS))
                    }
                }.setNegativeButton("Закрыть", null).show()
        }

        private fun editOrder(launcher: Launcher) {
            val prefs = launcher.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val names = (prefs.getString("order", null)?.split("|").orEmpty() + Groups.stock)
                .filter { it in Groups.stock }.distinct().toMutableList()
            val a = ArrayAdapter(launcher, android.R.layout.simple_list_item_1, names)
            AlertDialog.Builder(launcher).setTitle("Нажми на категорию, чтобы поднять её выше")
                .setAdapter(a, null)
                .setNeutralButton("Сбросить") { _, _ -> prefs.edit().remove("order").apply() }
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Сохранить") { _, _ -> prefs.edit().putString("order", names.joinToString("|")).apply() }
                .create().apply {
                    show()
                    listView.setOnItemClickListener { _, _, i, _ ->
                        if (i > 0) {
                            val value = names.removeAt(i)
                            names.add(i - 1, value)
                            a.notifyDataSetChanged()
                        }
                    }
                }
        }

        private fun visiblePersonalApps(launcher: Launcher): List<AppInfo> {
            val hidden = PreferenceManager2.getInstance(launcher).hiddenApps.firstBlocking()
            return launcher.appsView.appsStore.apps.filter {
                val component = it.componentName
                component != null && it.intent != null && it.user == Process.myUserHandle() &&
                    component.packageName != launcher.packageName && it.toComponentKey().toString() !in hidden
            }
        }

        private fun editCategories(launcher: Launcher) {
            val apps = visiblePersonalApps(launcher).distinctBy { it.componentName!!.packageName }.sortedBy { it.title.toString().lowercase() }
            val prefs = launcher.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val box = LinearLayout(launcher).apply { orientation = LinearLayout.VERTICAL }
            val search = EditText(launcher).apply { hint = "Найти приложение"; isSingleLine = true }
            val rows = ListView(launcher)
            val adapter = ArrayAdapter<String>(launcher, android.R.layout.simple_list_item_1, ArrayList())
            var filtered = apps
            fun update(query: String) {
                filtered = apps.filter { it.title.toString().contains(query, ignoreCase = true) }
                adapter.clear()
                adapter.addAll(filtered.map {
                    val group = prefs.getString("group:${it.componentName!!.packageName}", null)
                    val pin = if (it.componentName!!.packageName in pinnedKeys(prefs)) "★ " else ""
                    pin + if (group == null) it.title.toString() else "${it.title} · $group"
                })
            }
            rows.adapter = adapter
            box.addView(search)
            box.addView(rows, LinearLayout.LayoutParams(-1, (310 * launcher.resources.displayMetrics.density).toInt()))
            update("")
            search.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = update(s?.toString().orEmpty())
                override fun afterTextChanged(s: Editable?) = Unit
            })
            rows.setOnItemClickListener { _, _, i, _ ->
                val app = filtered.getOrNull(i) ?: return@setOnItemClickListener
                val key = "group:${app.componentName!!.packageName}"
                val pkg = app.componentName!!.packageName
                val names = listOf("Автоматически") + Groups.stock
                val choice = names.indexOf(prefs.getString(key, null)).coerceAtLeast(0)
                AlertDialog.Builder(launcher).setTitle(app.title)
                    .setSingleChoiceItems(names.toTypedArray(), choice) { dialog, n ->
                        val edit = prefs.edit()
                        if (n == 0) edit.remove(key) else edit.putString(key, names[n])
                        edit.apply()
                        dialog.dismiss()
                        update(search.text.toString())
                    }
                    .setNeutralButton(if (pkg in pinnedKeys(prefs)) "Открепить" else "Закрепить") { _, _ ->
                        val pins = pinnedKeys(prefs)
                        val next = if (pkg in pins) pins - pkg else (listOf(pkg) + pins).take(MAX_PINS)
                        prefs.edit().putString("pins", next.joinToString("|")).apply()
                        update(search.text.toString())
                    }
                    .setNegativeButton("Отмена", null).show()
            }
            AlertDialog.Builder(launcher).setTitle("Категории Arcstep").setView(box)
                .setNegativeButton("Готово", null).show()
        }
    }
}
