/*
 * Copyright 2026 Arcstep contributors
 * Licensed under the Apache License, Version 2.0.
 */
package app.lawnchair.arcstep

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Process
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.KeyEvent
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
    private val palette = ArcPalette(context)
    private val glyphs = ArcGlyphs()
    private val accent = palette.accent
    private var anchor = Pt(0f, 0f)
    private var finger = anchor
    private var branchOrigin = anchor
    private var rootLayout = WheelLayout(anchor, emptyList(), 0f, 0f)
    private var subLayout = rootLayout
    private var hovered = -1
    private var leaf = -1
    private var category: String? = null
    private var children = emptyList<AppInfo>()
    private var openedAt = 0L
    private var firstOpenedAt = 0L
    private var subGestureStart = anchor
    private var movedInFolder = false
    private var returnedInGesture = false
    private var transitionFrom = anchor
    private var initialGesture = true
    private var initialMoved = false
    private var backArmed = false
    private var multiTouch = false
    private var pointerDown = anchor
    private var pointerMoved = false
    private var tappedTarget = Radial.TAP_NONE
    private var tapGroup: String? = null
    private var tapWasAnimating = false
    private var drawnRaw: Float? = null
    private val closeGate = WheelCloseGate()
    private val ordered by lazy(LazyThreadSafetyMode.NONE) {
        val overrides = prefs.all
        val categories = HashMap<String, Int>()
        val collator = Collator.getInstance()
        currentApps().sortedWith { a, b ->
            // The phone shortcut occupies the first (top) slot whenever present.
            val phoneOrder = (if (a.componentName?.packageName in PHONE_PACKAGES) 0 else 1)
                .compareTo(if (b.componentName?.packageName in PHONE_PACKAGES) 0 else 1)
            if (phoneOrder != 0) phoneOrder else {
                val nameOrder = collator.compare(a.title.toString(), b.title.toString())
                if (nameOrder != 0) nameOrder else a.componentName.toString().compareTo(b.componentName.toString())
            }
        }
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
        List(MAX_PINS) { pinned.keys.elementAtOrNull(it) } + groupOrder.map { it.takeIf { name -> !ordered[name].isNullOrEmpty() } } + OPTIONS
    }
    private val branchTask = Runnable {
        val selected = slots.getOrNull(hovered)
        if (!closeGate.isClosing && parent != null && category == null && selected != null && selected != OPTIONS && selected !in pinned) {
            unfold(selected)
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
        text.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        isClickable = true
        isFocusableInTouchMode = true
    }

    private fun dp(n: Float) = n * resources.displayMetrics.density
    private fun layoutAt(point: Pt, count: Int, preferred: Float) =
        Radial.stable(point, width.toFloat(), height.toFloat(), count, dp(preferred), dp(38f), dp(20f), dp(5f))
    private val personalApps by lazy(LazyThreadSafetyMode.NONE) { visiblePersonalApps(launcher) }
    private fun currentApps() = personalApps
    private fun pulse() {
        if (prefs.getBoolean("haptic", true)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun beginAnimation(from: Pt) {
        transitionFrom = from
        drawnRaw = null
        openedAt = SystemClock.uptimeMillis()
        invalidate()
    }

    private fun root() {
        removeCallbacks(branchTask)
        val from = if (category != null) subLayout.center else rootLayout.center
        category = null
        hovered = -1
        leaf = -1
        children = emptyList()
        backArmed = false
        beginAnimation(from)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        getLocationOnScreen(loc)
        anchor = Pt(screenX - loc[0], screenY - loc[1])
        finger = anchor
        pointerDown = anchor
        rootLayout = layoutAt(anchor, slots.size, 119f)
        category = null
        firstOpenedAt = SystemClock.uptimeMillis()
        beginAnimation(anchor)
    }

    private fun unfold(name: String) {
        removeCallbacks(branchTask)
        val index = slots.indexOf(name)
        if (index < 0 || index >= rootLayout.nodes.size) return
        category = name
        branchOrigin = rootLayout.nodes[index]
        children = ordered[name].orEmpty().take(MAX_APPS)
        val extra = if (ordered[name].orEmpty().size > MAX_APPS) 1 else 0
        subLayout = layoutAt(branchOrigin, children.size + extra, 112f)
        leaf = -1
        backArmed = false
        subGestureStart = finger
        movedInFolder = false
        pulse()
        beginAnimation(branchOrigin)
    }

    private fun inControl(point: Pt, layout: WheelLayout) =
        point.dist(layout.center) <= layout.controlRadius + dp(5f)

    private fun activateRoot(index: Int) {
        val slot = slots.getOrNull(index) ?: return
        when {
            slot == OPTIONS -> {
                close { launcher.showDefaultOptions(rootLayout.center.x, rootLayout.center.y) }
            }
            slot in pinned -> {
                close { launch(pinned.getValue(slot)) }
            }
            else -> unfold(slot)
        }
    }

    /** The first stream belongs to Workspace; subsequent taps belong to this overlay. */
    fun updatePointer(event: MotionEvent): Boolean {
        if (closeGate.isClosing || parent == null) return false
        val action = event.actionMasked
        finger = Pt(event.rawX - loc[0], event.rawY - loc[1])
        if (action == MotionEvent.ACTION_CANCEL || event.pointerCount > 1 || multiTouch) {
            multiTouch = event.pointerCount > 1
            close()
            return false
        }
        if (action == MotionEvent.ACTION_DOWN) {
            pointerDown = finger
            pointerMoved = false
            tapGroup = category
            val layout = if (tapGroup == null) rootLayout else subLayout
            tapWasAnimating = (drawnRaw ?: 0f) < 1f
            tappedTarget = drawnRaw?.let { raw ->
                Radial.tapHit(finger, layout, transitionFrom, raw, dp(5f)) {
                    tapGroup != null || slots.getOrNull(it) != null
                }
            } ?: Radial.TAP_NONE
            backArmed = false
            returnedInGesture = false
            if (category != null) movedInFolder = true
            return true
        }
        if (action == MotionEvent.ACTION_MOVE) {
            val moved = finger.dist(pointerDown) >= dp(8f)
            if (moved) pointerMoved = true
            if (initialGesture && moved) initialMoved = true
            // Tiny touch jitter must not turn a tap into an automatic folder gesture.
            if (!initialGesture && !pointerMoved) return true
            if (category != null) {
                if (finger.dist(subGestureStart) >= dp(12f)) movedInFolder = true
                if (!inControl(finger, subLayout) && finger.dist(branchOrigin) > dp(27f)) backArmed = true
                if (backArmed && inControl(finger, subLayout)) {
                    pulse()
                    returnedInGesture = true
                    pointerDown = finger
                    root()
                } else {
                    val next = Radial.hit(finger, subLayout) { true }
                    if (next >= 0 && next != leaf) pulse()
                    leaf = next
                }
            } else if ((!initialGesture || initialMoved) && (!returnedInGesture || moved)) {
                val selected = Radial.hit(finger, rootLayout) { slots.getOrNull(it) != null }
                if (selected != hovered) {
                    hovered = selected
                    removeCallbacks(branchTask)
                    val slot = slots.getOrNull(selected)
                    if (slot != null) {
                        pulse()
                        if (slot != OPTIONS && slot !in pinned) postDelayed(branchTask, 140)
                    }
                }
                val slot = slots.getOrNull(selected)
                if (slot != null && slot != OPTIONS && slot !in pinned &&
                    rootLayout.nodes[selected].dist(finger) < dp(12f)) unfold(slot)
            }
            invalidate()
        }
        if (action == MotionEvent.ACTION_UP) {
            removeCallbacks(branchTask)
            val wasInitial = initialGesture
            initialGesture = false
            if (wasInitial && !initialMoved) {
                // A hold followed by release displays a stable, tappable root menu.
                requestFocus()
                return false
            }
            val group = category
            if (!wasInitial && !pointerMoved && finger.dist(pointerDown) < dp(8f) &&
                tapGroup == group && !returnedInGesture) {
                // Capture on DOWN: a moving icon stays the same target until release.
                when {
                    tappedTarget == Radial.TAP_CONTROL && group != null -> { pulse(); root(); requestFocus() }
                    tappedTarget == Radial.TAP_CONTROL -> close()
                    tappedTarget >= 0 && group != null -> {
                        val app = children.getOrNull(tappedTarget)
                        if (app != null) close { launch(app) } else close { showGroup(group) }
                    }
                    tappedTarget >= 0 -> {
                        activateRoot(tappedTarget)
                        if (!closeGate.isClosing && parent != null) requestFocus()
                    }
                    // If a transition has not drawn yet, do not activate hidden targets.
                    tapWasAnimating -> requestFocus()
                    else -> close()
                }
                invalidate()
                return false
            }
            if (group != null) {
                val hit = if (movedInFolder) Radial.hit(finger, subLayout) { true } else -1
                val app = children.getOrNull(hit)
                when {
                    app != null -> close { launch(app) }
                    hit >= 0 -> close { showGroup(group) }
                    !wasInitial && inControl(finger, subLayout) -> { pulse(); root(); requestFocus() }
                    // Releasing after entering a folder leaves it open for a second tap.
                    wasInitial || inControl(finger, subLayout) -> requestFocus()
                    else -> close()
                }
            } else {
                val hit = if (returnedInGesture && finger.dist(pointerDown) < dp(8f)) -1 else Radial.hit(finger, rootLayout) { slots.getOrNull(it) != null }
                when {
                    hit >= 0 -> { activateRoot(hit); if (!closeGate.isClosing && parent != null) requestFocus() }
                    // The back gesture may have changed the level while the finger was held.
                    returnedInGesture || (wasInitial && !inControl(finger, rootLayout)) -> requestFocus()
                    else -> close()
                }
            }
            invalidate()
            return false
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        updatePointer(event)
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (!closeGate.isClosing) {
                if (category != null) root() else close()
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun launch(app: AppInfo) {
        app.intent?.let { launcher.startActivitySafely(null, it, app) }
    }

    private fun close(afterClose: () -> Unit = {}) {
        val layer = parent as? ViewGroup ?: return
        closeGate.request(
            enqueue = { finish ->
                removeCallbacks(branchTask)
                invalidate()
                // Never mutate the child array during touch dispatch. removeView may
                // itself send ACTION_CANCEL before clearing the child's parent.
                layer.post { finish() }
            },
            remove = {
                if (parent !== layer) {
                    false
                } else {
                    layer.removeView(this)
                    true
                }
            },
            afterClose = afterClose,
        )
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
        paint.color = if (selected) accent else palette.connector
        paint.strokeWidth = dp(if (selected) 2f else 1.25f)
        paint.strokeCap = Paint.Cap.ROUND
        c.drawLine(from.x, from.y, to.x, to.y, paint)
    }

    private fun node(c: Canvas, p: Pt, r: Float, title: String, selected: Boolean, app: AppInfo? = null) {
        circle(c, p, r + dp(if (selected) 2f else 1f), if (selected) accent else palette.outline)
        circle(c, p, r, if (selected) palette.selected else palette.surface)
        val bmp = app?.bitmap?.icon
        if (bmp != null && !bmp.isRecycled) {
            val b = r * .72f
            dst.set(p.x - b, p.y - b, p.x + b, p.y + b)
            paint.color = Color.WHITE
            c.drawBitmap(bmp, null, dst, paint)
        } else {
            glyphs.draw(c, title, p, r * 1.15f, if (selected) palette.activeInk else palette.nodeInk)
        }

    }

    private fun control(canvas: Canvas, position: Pt, radius: Float, glyph: String) {
        circle(canvas, position, radius + dp(1.5f), accent)
        circle(canvas, position, radius, palette.selected)
        glyphs.draw(canvas, glyph, position, radius * 1.1f, palette.activeInk)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (closeGate.isClosing) return
        val raw = if (ValueAnimator.areAnimatorsEnabled()) ((SystemClock.uptimeMillis() - openedAt) / 190f).coerceIn(0f, 1f) else 1f
        drawnRaw = raw
        val progress = Radial.ease(raw)
        val group = category
        val layout = if (group == null) rootLayout else subLayout
        val center = Radial.mix(transitionFrom, layout.center, progress)
        val shade = if (ValueAnimator.areAnimatorsEnabled()) ((SystemClock.uptimeMillis() - firstOpenedAt) / 160f).coerceIn(0f, 1f) else 1f
        canvas.drawColor((palette.scrim and 0x00ffffff) or ((215 * shade).toInt() shl 24))
        layout.nodes.forEachIndexed { index, target ->
            val slot = if (group == null) slots.getOrNull(index) else null
            if (group == null && slot == null) return@forEachIndexed
            val app = if (group == null) slot?.let { pinned[it] } else children.getOrNull(index)
            val selected = if (group == null) index == hovered else index == leaf
            val title = app?.title?.toString() ?: slot ?: "Ещё"
            val point = Radial.mix(transitionFrom, target, progress)
            if (raw > .12f) {
                line(canvas, center, point, selected)
                // Taps use these visible positions; continuous drags use fixed compass slots.
                canvas.save()
                val scale = .65f + .35f * progress
                canvas.scale(scale, scale, point.x, point.y)
                node(canvas, point, layout.iconRadius, title, selected, app)
                canvas.restore()
            }
        }
        if (raw >= .95f) {
            val labelBoxes = ArrayList<RectF>()
            val occupied = layout.nodes.filterIndexed { index, _ -> group != null || slots.getOrNull(index) != null }
                .map { point ->
                    val r = layout.iconRadius + dp(3f)
                    RectF(point.x - r, point.y - r, point.x + r, point.y + r)
                } + RectF(layout.center.x - layout.controlRadius - dp(3f),
                    layout.center.y - layout.controlRadius - dp(3f),
                    layout.center.x + layout.controlRadius + dp(3f),
                    layout.center.y + layout.controlRadius + dp(3f))
            layout.nodes.forEachIndexed { index, point ->
                val slot = if (group == null) slots.getOrNull(index) else null
                if (group == null && slot == null) return@forEachIndexed
                val app = if (group == null) slot?.let { pinned[it] } else children.getOrNull(index)
                val name = app?.title?.toString() ?: slot ?: "Ещё"
                text.textSize = dp(10f)
                val short = TextUtils.ellipsize(name, text, dp(61f), TextUtils.TruncateAt.END)
                val tw = text.measureText(short, 0, short.length)
                val x = point.x.coerceIn(tw / 2f + dp(3f), width - tw / 2f - dp(3f))
                val y = if (point.y < layout.center.y - dp(10f)) point.y - layout.iconRadius - dp(4f)
                    else point.y + layout.iconRadius + dp(12f)
                val box = RectF(x - tw / 2f - dp(2f), y - dp(10f),
                    x + tw / 2f + dp(2f), y + dp(3f))
                if (box.top >= 0f && box.bottom <= height &&
                    occupied.none { RectF.intersects(it, box) } &&
                    labelBoxes.none { RectF.intersects(it, box) }) {
                    labelBoxes.add(box)
                    caption(canvas, short, Pt(x, y), 10f, dp(61f), palette.ink)
                }
            }
        }
        // Draw exactly one control on top of its own reserved area, not under a leaf.
        control(canvas, center, layout.controlRadius, if (group == null) "×" else "←")
        val rootSlot = slots.getOrNull(hovered)
        val label = if (group != null) {
            children.getOrNull(leaf)?.title ?: if (leaf >= 0) "Показать все" else group
        } else {
            rootSlot?.let { pinned[it]?.title ?: it } ?: "Проведи или нажми на иконку"
        }
        val hintY = if (layout.center.y > height * .5f) dp(42f) else height - dp(37f)
        text.textSize = dp(14f)
        val fitted = TextUtils.ellipsize(label, text, width * .78f, TextUtils.TruncateAt.END)
        val hw = text.measureText(fitted, 0, fitted.length) / 2f + dp(16f)
        paint.color = palette.surface
        val hintBox = RectF(width * .5f - hw, hintY - dp(21f), width * .5f + hw, hintY + dp(10f))
        fun intersectsHint(p: Pt, r: Float): Boolean =
            RectF.intersects(hintBox, RectF(p.x - r, p.y - r, p.x + r, p.y + r))
        if (!intersectsHint(layout.center, layout.controlRadius) &&
            layout.nodes.none { intersectsHint(it, layout.iconRadius + dp(3f)) }) {
            canvas.drawRoundRect(hintBox, dp(16f), dp(16f), paint)
            caption(canvas, fitted, Pt(width * .5f, hintY), 14f, width * .78f, palette.nodeInk)
        }
        if (raw < 1f) postInvalidateOnAnimation()
    }

    companion object {
        private const val PREFS = WheelBackup.PREFS_NAME
        private const val OPTIONS = "Экран"
        private const val PIN = "pin:"
        private const val MAX_PINS = 2
        private fun pinnedKeys(prefs: android.content.SharedPreferences) =
            prefs.getString("pins", null)?.split("|").orEmpty().filter { it.isNotBlank() }.distinct().take(MAX_PINS)
        private const val MAX_APPS = 6
        private val PHONE_PACKAGES = setOf("com.samsung.android.dialer", "com.google.android.dialer", "com.android.dialer")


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
