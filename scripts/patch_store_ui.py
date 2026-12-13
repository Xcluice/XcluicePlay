#!/usr/bin/env python3
"""Applies v1.4.1 Play Store Material 3 bottom-nav active/inactive icons & strict Apps/Games separation."""
from pathlib import Path
import sys

target = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("app/src/main/java/com/xcluice/play/MainActivity.kt")
src = target.read_text(encoding="utf-8")

# 1. Material 3 bottom nav: outline vs filled icons, 64dp pill, 22dp icon, tinted active label
old_nav = '''        val items = listOf(
            Triple("games", "Games", R.drawable.ic_nav_games),
            Triple("apps", "Apps", R.drawable.ic_nav_apps),
            Triple("me", "Me", R.drawable.ic_nav_me),
            Triple("manage", "Manage", R.drawable.ic_nav_manage)
        )

        items.forEach { (id, label, iconRes) ->
            val active = (id == primaryTab)
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (primaryTab != id) {
                        primaryTab = id
                        clearSearch()
                        renderSubTabs()
                        renderBottomNav(animatePill = true)
                        mainScroll.scrollTo(0, 0)
                        renderContent(animate = true)
                    }
                }
            }

            val pillFrame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(58), dp(32)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            if (active) {
                val pillBg = View(this).apply {
                    background = roundedBg(cNavPill(), 16)
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                if (animatePill) {
                    pillBg.scaleX = 0.50f
                    pillBg.alpha = 0.35f
                    pillBg.animate()
                        .scaleX(1f)
                        .alpha(1f)
                        .setDuration(240L)
                        .setInterpolator(OvershootInterpolator(1.4f))
                        .start()
                }
                pillFrame.addView(pillBg)
            }
            pillFrame.addView(ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(if (active) cNavPillText() else cSubText())
                layoutParams = FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER)
            })
            if (id == "manage" && realUpdates > 0) {
                pillFrame.addView(TextView(this).apply {
                    text = realUpdates.toString()
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = roundedBg(cPlayGreen(), 8)
                    setPadding(dp(4), 0, dp(4), 0)
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(15), Gravity.TOP or Gravity.END).apply {
                        marginEnd = dp(4)
                    }
                })
            }
            col.addView(pillFrame)

            col.addView(TextView(this).apply {
                text = label
                textSize = 11.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (active) cText() else cSubText())'''

new_nav = '''        class NavTabItem(val id: String, val label: String, val outlineRes: Int, val filledRes: Int)
        val items = listOf(
            NavTabItem("games", "Games", R.drawable.ic_nav_games, R.drawable.ic_nav_games_filled),
            NavTabItem("apps", "Apps", R.drawable.ic_nav_apps, R.drawable.ic_nav_apps_filled),
            NavTabItem("me", "Me", R.drawable.ic_nav_me, R.drawable.ic_nav_me_filled),
            NavTabItem("manage", "Manage", R.drawable.ic_nav_manage, R.drawable.ic_nav_manage_filled)
        )

        items.forEach { item ->
            val id = item.id
            val label = item.label
            val active = (id == primaryTab)
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (primaryTab != id) {
                        primaryTab = id
                        clearSearch()
                        renderSubTabs()
                        renderBottomNav(animatePill = true)
                        mainScroll.scrollTo(0, 0)
                        renderContent(animate = true)
                    }
                }
            }

            val pillFrame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(32)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            if (active) {
                val pillBg = View(this).apply {
                    background = roundedBg(cNavPill(), 16)
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                if (animatePill) {
                    pillBg.scaleX = 0.50f
                    pillBg.alpha = 0.35f
                    pillBg.animate()
                        .scaleX(1f)
                        .alpha(1f)
                        .setDuration(240L)
                        .setInterpolator(OvershootInterpolator(1.4f))
                        .start()
                }
                pillFrame.addView(pillBg)
            }
            pillFrame.addView(ImageView(this).apply {
                setImageResource(if (active) item.filledRes else item.outlineRes)
                setColorFilter(if (active) cNavPillText() else cSubText())
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            })
            if (id == "manage" && realUpdates > 0) {
                pillFrame.addView(TextView(this).apply {
                    text = realUpdates.toString()
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = roundedBg(cPlayGreen(), 8)
                    setPadding(dp(4), 0, dp(4), 0)
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(15), Gravity.TOP or Gravity.END).apply {
                        marginEnd = dp(4)
                    }
                })
            }
            col.addView(pillFrame)

            col.addView(TextView(this).apply {
                text = label
                textSize = 11.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (active) (if (isDark) cNavPillText() else cText()) else cSubText())'''

if old_nav in src:
    src = src.replace(old_nav, new_nav, 1)
elif "NavTabItem(" not in src:
    raise RuntimeError("Could not find renderBottomNav block")

# 2. Keep Apps screen strictly free of Games (featured, developer releases, and full list)
old_feat = 'val featured = StoreCatalog.APPS.filter { it.featured && (primaryTab != "games" || it.tab == "games") }'
new_feat = 'val featured = StoreCatalog.APPS.filter { it.featured && it.tab == primaryTab }'
if old_feat in src:
    src = src.replace(old_feat, new_feat, 1)

old_comm = 'val community = StoreCatalog.communityApps.filter { primaryTab != "games" || it.tab == "games" }'
new_comm = 'val community = StoreCatalog.communityApps.filter { it.tab == primaryTab }'
if old_comm in src:
    src = src.replace(old_comm, new_comm, 1)

old_for_you_bottom = '''        if (primaryTab == "apps") {
            val gamesList = all.filter { it.tab == "games" }
            contentContainer.addView(sectionHeader("Xcluice Games", "Tap any game for screenshots, What's New & direct install"))
            gamesList.forEach { app ->
                val row = buildAppRowCard(app)
                if (animate) animateCardEnter(row, animIdx++)
                contentContainer.addView(row)
            }

            contentContainer.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(8)) })
            contentContainer.addView(sectionHeader("All Android Apps (${all.size})", "Every signed APK on Xcluice Play"))
            all.forEach { app ->
                val row = buildAppRowCard(app)
                contentContainer.addView(row)
            }
        } else {
            val utilsList = all.filter { it.tab == "apps" }.take(8)
            contentContainer.addView(sectionHeader("Essential Xcluice Utilities", "Tap any app for screenshots, What's New & direct install"))
            utilsList.forEach { app ->
                val row = buildAppRowCard(app)
                if (animate) animateCardEnter(row, animIdx++)
                contentContainer.addView(row)
            }
        }'''

new_for_you_bottom = '''        if (primaryTab == "apps") {
            val appsOnly = all.filter { it.tab == "apps" }
            contentContainer.addView(sectionHeader("All Android Apps (${appsOnly.size})", "Every signed app on Xcluice Play"))
            appsOnly.forEach { app ->
                val row = buildAppRowCard(app)
                if (animate) animateCardEnter(row, animIdx++)
                contentContainer.addView(row)
            }
        } else {
            val gamesOnly = all.filter { it.tab == "games" }
            contentContainer.addView(sectionHeader("All Xcluice Games (${gamesOnly.size})", "Tap any game for screenshots, What's New & direct install"))
            gamesOnly.forEach { app ->
                val row = buildAppRowCard(app)
                if (animate) animateCardEnter(row, animIdx++)
                contentContainer.addView(row)
            }
        }'''

if old_for_you_bottom in src:
    src = src.replace(old_for_you_bottom, new_for_you_bottom, 1)
elif 'val appsOnly = all.filter { it.tab == "apps" }' not in src:
    raise RuntimeError("Could not find renderForYouView bottom block")

# 3. Top Charts: keep Apps Top Charts strictly free of Games (and Games Top Charts strictly Games)
old_charts = '''    private fun renderTopChartsView(animate: Boolean) {
        val all = StoreCatalog.allApps()
        val filters = listOf("All", "Games", "Productivity", "Tools", "Communication", "Personalization")
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(12))
        }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filters.forEach { f ->
            val active = (f == chartFilter)
            val chip = TextView(this).apply {
                text = f
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (active) cPlayTonalText() else cSubText())
                background = rippleRounded(if (active) cPlayTonal() else cBg(), 10, if (active) null else cBorder())
                setPadding(dp(14), dp(7), dp(14), dp(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    if (chartFilter != f) {
                        chartFilter = f
                        renderContent(animate = true)
                    }
                }
            }
            attachPressSpring(chip, 0.94f)
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        contentContainer.addView(chipScroll)

        val list = when (chartFilter) {
            "All" -> if (primaryTab == "games") all.filter { it.tab == "games" } + all.filter { it.tab != "games" } else all
            "Games" -> all.filter { it.tab == "games" }
            else -> all.filter { it.category == chartFilter }
        }'''

new_charts = '''    private fun renderTopChartsView(animate: Boolean) {
        val tabApps = StoreCatalog.allApps().filter { it.tab == primaryTab }
        val filters = if (primaryTab == "games") {
            listOf("All", "Action", "Strategy")
        } else {
            listOf("All", "Productivity", "Tools", "Communication", "Personalization")
        }
        if (!filters.contains(chartFilter)) chartFilter = "All"

        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(12))
        }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filters.forEach { f ->
            val active = (f == chartFilter)
            val chip = TextView(this).apply {
                text = f
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (active) cPlayTonalText() else cSubText())
                background = rippleRounded(if (active) cPlayTonal() else cBg(), 10, if (active) null else cBorder())
                setPadding(dp(14), dp(7), dp(14), dp(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    if (chartFilter != f) {
                        chartFilter = f
                        renderContent(animate = true)
                    }
                }
            }
            attachPressSpring(chip, 0.94f)
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        contentContainer.addView(chipScroll)

        val list = if (chartFilter == "All") tabApps else tabApps.filter { it.category == chartFilter }'''

if old_charts in src:
    src = src.replace(old_charts, new_charts, 1)
elif 'val tabApps = StoreCatalog.allApps().filter { it.tab == primaryTab }' not in src:
    raise RuntimeError("Could not find renderTopChartsView block")

target.write_text(src, encoding="utf-8")
print("patch_store_ui.py applied cleanly to", target)
