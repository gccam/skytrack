package dev.skytrack.ui

import dev.skytrack.SkyTrackSettings
import dev.skytrack.data.Accessories
import dev.skytrack.data.AuctionPrices
import dev.skytrack.data.Bazaar
import dev.skytrack.data.Catalog
import dev.skytrack.data.Prices
import dev.skytrack.data.Upgrades
import dev.skytrack.data.ItemDatabase
import dev.skytrack.data.ItemFacts
import dev.skytrack.data.ItemFilter
import dev.skytrack.data.ItemLore
import dev.skytrack.data.PlayerData
import dev.skytrack.data.Progression
import dev.skytrack.data.Skill
import dev.skytrack.data.SkyblockItem
import dev.skytrack.data.Tags
import dev.skytrack.gui.ItemIcons
import net.minecraft.client.Minecraft
import net.sbo.guilib.core.controls.Toaster
import net.sbo.guilib.core.dom.Clipboard
import net.sbo.guilib.core.dom.Element
import net.sbo.guilib.core.dom.Ref
import net.sbo.guilib.core.dom.component
import net.sbo.guilib.core.dsl.*
import net.sbo.guilib.core.event.KeyboardEvent
import net.sbo.guilib.fabric.GuiLib
import java.util.Locale

/**
 * The SkyTrack window, built with SBO GuiLib (Kotlin DSL + CSS in assets/skytrack/ui/skytrack.css).
 *
 * Layout: nav sidebar (Items, open item tabs, skills, Settings at the bottom), a top bar
 * (quick links / title, search, filter, zoom) and a scrolling content area. Double-click a
 * card to open the item in its own tab.
 *
 * UI state lives in [Nav] so it survives closing and reopening the window. Handlers change
 * it and call `rerender()`; the data layer (Catalog, ItemFilter, ...) stays in Java.
 */
object SkyTrackUi {
    @JvmStatic
    fun open() {
        ItemIcons.clear() // pick up resource packs loaded since last time
        GuiLib.open(App, stylesheets = listOf("skytrack:ui/skytrack.css"), title = "SkyTrack")
    }
}

private enum class Page { ITEMS, ACCESSORIES, SKILL, SLAYER, DETAIL, SETTINGS }

/** Window state, remembered between openings. */
private object Nav {
    var page = Page.ITEMS
    var returnPage = Page.ITEMS
    var skill = Skill.MINING
    var slayer = "zombie"
    var tag: String? = null          // quick-link chip on the Items page; null = All
    var search = ""
    var accSearch = ""
    var accView = "all"              // all / owned / missing / unrecombed
    var accSort = "name"             // name / rarity / ah / craft
    var filterOpen = false
    val filters = HashMap<String, ItemFilter>()
    val tabs = ArrayList<Catalog.Entry>()
    var detail: Catalog.Entry? = null
    var piece = 0

    fun filter(): ItemFilter = filters.getOrPut(
        when (page) {
            Page.SKILL -> "skill:$skill"
            Page.SLAYER -> "slayer:$slayer"
            Page.ACCESSORIES -> "accessories"
            else -> "items"
        }
    ) { ItemFilter() }

    fun go(p: Page, s: Skill = skill, boss: String = slayer) {
        page = p; skill = s; slayer = boss; filterOpen = false
    }

    /** The search text of the current page (Items and Accessories each have their own). */
    var pageSearch: String
        get() = if (page == Page.ACCESSORIES) accSearch else search
        set(v) { if (page == Page.ACCESSORIES) accSearch = v else search = v }

    fun back() = go(if (returnPage == Page.DETAIL) Page.ITEMS else returnPage)

    fun openDetail(e: Catalog.Entry) {
        if (page != Page.DETAIL) returnPage = page
        tabs.removeIf { it.key() == e.key() }
        tabs.add(e)
        while (tabs.size > MAX_TABS) tabs.removeAt(0)
        detail = e
        piece = 0
        page = Page.DETAIL
        filterOpen = false
    }

    fun closeTab(e: Catalog.Entry) {
        tabs.removeIf { it.key() == e.key() }
        if (detail?.key() == e.key()) {
            if (tabs.isEmpty()) { detail = null; if (page == Page.DETAIL) back() }
            else { detail = tabs.last(); piece = 0 }
        }
    }
}

private const val MAX_TABS = 5
private const val PAGE_SIZE = 90

/** Skills listed in the sidebar. */
private val BASE_SKILLS = listOf(Skill.MINING, Skill.FORAGING, Skill.COMBAT, Skill.FISHING)

/** Activity tag whose items a skill page shows when its progression file is empty. */
private val SKILL_TAGS = mapOf(
    Skill.MINING to Tags.MINING, Skill.FORAGING to Tags.FORAGING, Skill.COMBAT to Tags.COMBAT,
    Skill.FISHING to Tags.FISHING, Skill.FARMING to Tags.FARMING,
)

private val SLAYER_ICONS = mapOf(
    "zombie" to "rotten_flesh", "spider" to "cobweb", "wolf" to "bone",
    "enderman" to "ender_pearl", "blaze" to "blaze_powder", "vampire" to "redstone",
)

private val SKILL_ICONS = mapOf(
    Skill.FARMING to "golden_hoe", Skill.MINING to "diamond_pickaxe", Skill.COMBAT to "iron_sword",
    Skill.FORAGING to "jungle_sapling", Skill.FISHING to "fishing_rod", Skill.ENCHANTING to "enchanting_table",
    Skill.ALCHEMY to "brewing_stand", Skill.TAMING to "bone", Skill.CARPENTRY to "crafting_table",
)

private val TAG_ICONS = mapOf(
    Tags.COMBAT to "iron_sword", Tags.SLAYER to "rotten_flesh", Tags.DUNGEONS to "wither_skeleton_skull",
    Tags.CRIMSON to "magma_cream", Tags.MINING to "diamond_pickaxe", Tags.FORAGING to "oak_log",
    Tags.FARMING to "wheat", Tags.FISHING to "fishing_rod", Tags.HUNTING to "lead", Tags.RIFT to "ender_eye",
)

private val TAG_COLORS = mapOf(
    Tags.COMBAT to 0xFF7A6B, Tags.SLAYER to 0xFF9F43, Tags.DUNGEONS to 0xB28DFF, Tags.CRIMSON to 0xFF6B9A,
    Tags.MINING to 0x56D4E8, Tags.FORAGING to 0x6BD68A, Tags.FARMING to 0xF2D15C, Tags.FISHING to 0x5EA8FF,
    Tags.HUNTING to 0xD2A26B, Tags.RIFT to 0xE07BE0,
)

private const val ACCENT = 0x6C8CFF

/** Everything a render helper needs besides the builder. */
private class Ctx(
    val rerender: () -> Unit,
    val limit: Int,
    val setLimit: (Int) -> Unit,
    val filterRef: Ref<Element?>,
    val searchRef: Ref<Element?>,
    val quickRef: Ref<Element?>,
    val toast: Toaster,
    val clipboard: Clipboard,
) {
    /** Starts a Hypixel sync and reports the result as a toast. */
    fun sync(quiet: Boolean = false) {
        val st = SkyTrackSettings.get()
        val name = st.playerName.ifBlank { Minecraft.getInstance().user.name }
        PlayerData.sync(st.hypixelApiKey, name, st.profileName).thenAccept { err ->
            if (err == null) {
                toast.success("${PlayerData.ownedCount()} item types owned · ${PlayerData.donatedCount()} donated",
                    title = "Synced ${PlayerData.player()} (${PlayerData.profile()})")
            } else if (!quiet) {
                toast.error(err, title = "Hypixel sync")
            }
            GuiLib.runOnUi { rerender() }
        }
        rerender()
    }
}

private class Results(
    val entries: List<Catalog.Entry>,
    val steps: Map<String, String>,
    val mp: Map<String, Accessories.Option> = mapOf(),
)

private val App = component("SkyTrack") {
    val rerender = useForceUpdate()
    val settings = SkyTrackSettings.get()
    var limit by useState(PAGE_SIZE)
    val contentRef = useElementRef()
    val filterRef = useElementRef()
    val searchRef = useElementRef()
    val quickRef = useElementRef()
    val toast = useToast()
    val clipboard = useClipboard()

    useScreenScale(2f * settings.zoomPercent / 100f)
    useBackgroundBlur(settings.blurBackground)
    useBodyClass("font-mc", settings.minecraftFont)

    // Ctrl+F jumps to the search box (switching to the Items page if needed).
    useDocumentEvent("keydown") { e ->
        val k = e as KeyboardEvent
        if (k.ctrlKey && k.key.equals("f", ignoreCase = true)) {
            if (Nav.page != Page.ITEMS && Nav.page != Page.ACCESSORIES) { Nav.go(Page.ITEMS); rerender() }
            searchRef.current?.focus()
            e.preventDefault()
        }
    }

    // Item data, tooltips, recipes and prices load in the background: re-render as they arrive.
    val seenPrices = useRef(-1L)
    val lastPriceRender = useRef(0L)
    useInterval(400) {
        val loadingLore = Nav.page == Page.DETAIL && Nav.detail?.let { d ->
            ItemLore.get(d.pieces()[Nav.piece.coerceIn(0, d.pieces().size - 1)].id()).state() == ItemLore.State.LOADING
        } == true
        // Prices and recipes trickle in for a while; redraw for them at most every 1.5 s, not every tick.
        val pricePage = Nav.page == Page.ACCESSORIES || Nav.page == Page.DETAIL
        val now = System.currentTimeMillis()
        val priceUpdate = pricePage && now - lastPriceRender.current >= 1500 &&
            (Prices.version() != seenPrices.current || AuctionPrices.scanning())
        if (priceUpdate) {
            seenPrices.current = Prices.version()
            lastPriceRender.current = now
        }
        if (ItemDatabase.all().isEmpty() || loadingLore || PlayerData.state() == PlayerData.State.SYNCING || priceUpdate) rerender()
    }
    if (Nav.page == Page.ACCESSORIES || Nav.page == Page.DETAIL) Prices.ensureFresh()

    // Escape closes the filter, then leaves an item tab, then closes the window.
    useEscapeBack(Nav.filterOpen || Nav.page == Page.DETAIL) {
        if (Nav.filterOpen) Nav.filterOpen = false else Nav.back()
        rerender()
    }

    // A click outside the filter button/popover closes the popover.
    useDocumentEvent("mousedown") { e ->
        val wrap = filterRef.current
        if (Nav.filterOpen && (wrap == null || !wrap.contains(e.target))) {
            Nav.filterOpen = false
            rerender()
        }
    }

    val f = Nav.filter()
    // The scroll position resets when the list really changes, not when prices re-sort it.
    val scrollKey = listOf(
        Nav.page, Nav.skill, Nav.search, Nav.tag, f.key(), settings.hideUnobtainable, settings.museumOnly,
        settings.sort, ItemDatabase.all().size, Nav.accSearch, Nav.accView, Nav.accSort,
    ).joinToString("|")
    val priceSorted = Nav.page == Page.ACCESSORIES && (Nav.accSort == "ah" || Nav.accSort == "craft" || Nav.accView == "mp")
    val resultsKey = scrollKey + "|" + PlayerData.syncedAt() + "|" + Upgrades.version() + "|" + (if (priceSorted) Prices.version() else 0)
    val results = useMemo(resultsKey) {
        when (Nav.page) {
            Page.ITEMS -> query(f, settings)
            Page.ACCESSORIES -> accessoryQuery(f, settings)
            else -> Results(listOf(), mapOf())
        }
    }
    useEffect(scrollKey) { limit = PAGE_SIZE }

    val ctx = Ctx(rerender, limit, { limit = it }, filterRef, searchRef, quickRef, toast, clipboard)

    // Auto-sync player data when the window opens, at most every 10 minutes.
    useEffect {
        if (settings.autoSync && settings.hypixelApiKey.isNotBlank() && PlayerData.stale(10 * 60_000L)) ctx.sync(quiet = true)
    }

    div(className = "window") {
        sidebar(ctx)
        div(className = "main") {
            topBar(ctx)
            if (Nav.page == Page.ITEMS && PlayerData.hasData() && PlayerData.museumAvailable()) museumBar(ctx)
            if (Nav.page == Page.ACCESSORIES) accessoryBar(ctx)
            // Keyed by page and filters, so it starts at the top whenever they change.
            scroll(
                className = "content guilib-autohide",
                key = "${Nav.page}|${Nav.skill}|${Nav.slayer}|${Nav.detail?.key()}|$scrollKey",
                ref = contentRef,
                onScroll = { e ->
                    val el = contentRef.current
                    val list = Nav.page == Page.ITEMS || Nav.page == Page.ACCESSORIES
                    val grouped = Nav.page == Page.SKILL || Nav.page == Page.SLAYER
                    if ((list || grouped) && el != null && e.scrollTop >= el.maxScrollTop - 200f &&
                        (if (list) ctx.limit < results.entries.size else ctx.limit < 3000)
                    ) ctx.setLimit(ctx.limit + PAGE_SIZE)
                },
            ) {
                when (Nav.page) {
                    Page.ITEMS -> itemsPage(ctx, results)
                    Page.ACCESSORIES -> itemsPage(ctx, results, prices = true)
                    Page.SKILL -> skillPage(ctx)
                    Page.SLAYER -> slayerPage(ctx)
                    Page.DETAIL -> detailPage(ctx)
                    Page.SETTINGS -> settingsPage(ctx)
                }
            }
            if ((Nav.page == Page.ITEMS || Nav.page == Page.ACCESSORIES) && results.entries.isNotEmpty()) {
                div(className = "footer") {
                    span(className = "footer-left") { +"Double-click an item for details" }
                    val n = results.entries.size
                    span { +(String.format(Locale.ROOT, "%,d", n) + if (n == 1) " entry" else " entries") }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- data

private fun query(f: ItemFilter, st: SkyTrackSettings): Results {
    val tag = Nav.tag
    // Upgrade-path order groups each base item with its upgrades; it falls back to A–Z under a rarity filter.
    val chainOrder = st.sort == "path" && f.rarities.isEmpty()
    val matched = Catalog.query(st.museumOnly, Nav.search, { e ->
        (tag == null || e.tags().contains(tag)) && f.test(e) &&
            !(st.hideUnobtainable && e.pieces().all { it.hiddenByDefault() })
    }, chainOrder)
    val entries = when (st.sort) {
        "rarity" -> matched.sortedWith(compareByDescending<Catalog.Entry> { it.tierRank() }.thenBy { SkyblockItem.sortKey(it.name()) })
        "price" -> matched.sortedByDescending { it.sellPrice() }
        else -> matched
    }
    if (!chainOrder) return Results(entries, mapOf())

    // Step labels ("2/3") for entries whose upgrade chain has more than one visible entry.
    val sizes = entries.groupingBy { it.chainKey() }.eachCount()
    val seen = HashMap<String, Int>()
    val steps = HashMap<String, String>()
    for (e in entries) {
        val size = sizes[e.chainKey()] ?: 1
        if (size > 1) steps[e.key()] = "${seen.merge(e.chainKey(), 1, Int::plus)}/$size"
    }
    return Results(entries, steps)
}

/** Every accessory (museum or not), filtered by the Accessories view and sorted by name, rarity or price. */
private fun accessoryQuery(f: ItemFilter, st: SkyTrackSettings): Results {
    val q = Nav.accSearch.trim().lowercase(Locale.ROOT)
    val synced = PlayerData.hasData()
    // "Cheapest MP": one best option per family (+ recombobulators), cheapest coins per MP first.
    if (Nav.accView == "mp") {
        val options = Accessories.cheapestMp()
            .map { Catalog.single(it.item()) to it }
            .filter { (e, _) -> e.matchesText(q) && f.test(e) }
        return Results(options.map { it.first }, mapOf(), options.associate { (e, o) -> e.key() to o })
    }
    val list = ItemDatabase.all().asSequence()
        .filter { it.category() == "ACCESSORY" && !(st.hideUnobtainable && it.hiddenByDefault()) }
        .map { Catalog.single(it) }
        .filter { e -> e.matchesText(q) && f.test(e) }
        .filter { e ->
            val id = e.key()
            when (Nav.accView) {
                "owned" -> !synced || PlayerData.ownsOrUpgraded(e)
                "missing" -> !synced || !PlayerData.ownsOrUpgraded(e)
                // Only the best one you own in each family is worth recombobulating.
                "unrecombed" -> !synced || (PlayerData.owns(id) && !PlayerData.recombobulated(id) &&
                    Accessories.counts(id) && Accessories.better(id).none { PlayerData.owns(it) })
                else -> true
            }
        }
        .toList()
    val byName = compareBy<Catalog.Entry> { SkyblockItem.sortKey(it.name()) }
    val sorted = when (Nav.accSort) {
        "rarity" -> list.sortedWith(compareByDescending<Catalog.Entry> { it.tierRank() }.then(byName))
        // Unknown prices go last; cheapest first.
        "ah" -> list.sortedWith(compareBy<Catalog.Entry> { Prices.ah(it.key()).let { p -> if (p.isNaN()) Double.MAX_VALUE else p } }.then(byName))
        "craft" -> list.sortedWith(compareBy<Catalog.Entry> { craftTotal(it.key()) ?: Double.MAX_VALUE }.then(byName))
        else -> list.sortedWith(byName)
    }
    return Results(sorted, mapOf())
}

/** Display name for an item ID or "set:KEY". */
private fun itemName(key: String): String =
    if (key.startsWith("set:")) Catalog.pretty(key.substring(4)) + " set"
    else ItemDatabase.get(key).map { it.name() }.orElse(Catalog.pretty(key))

/** Full craft cost, or null if it has no recipe, is loading, or an ingredient has no price. */
private fun craftTotal(id: String): Double? = Prices.craft(id)?.takeIf { it.complete() && !it.loading() }?.total()

// ---------------------------------------------------------------- sidebar

private fun NodeBuilder.sidebar(ctx: Ctx) {
    div(className = "sidebar") {
        div(className = "logo") {
            div(className = "logo-mark") { +"S" }
            span(className = "logo-name") { +"SkyTrack" }
        }
        div(className = "nav-scroll guilib-autohide") {
            navItem(ctx, "Items", ItemIcons.vanilla("chest"), Nav.page == Page.ITEMS) { Nav.go(Page.ITEMS) }
            navItem(ctx, "Accessories", ItemIcons.vanilla("emerald"), Nav.page == Page.ACCESSORIES) { Nav.go(Page.ACCESSORIES) }

            if (Nav.tabs.isNotEmpty()) {
                div(className = "nav-section") { +"OPEN" }
                for (t in Nav.tabs.toList()) {
                    val sel = Nav.page == Page.DETAIL && Nav.detail?.key() == t.key()
                    navItem(ctx, t.name(), ItemIcons.of(t.icon()), sel, key = "tab:" + t.key(),
                        onClose = { Nav.closeTab(t) }) { Nav.openDetail(t) }
                }
            }

            div(className = "nav-section") { +"SKILLS" }
            for (s in BASE_SKILLS) {
                navItem(ctx, s.displayName(), ItemIcons.vanilla(SKILL_ICONS[s] ?: "book"),
                    Nav.page == Page.SKILL && Nav.skill == s, key = "skill:$s") { Nav.go(Page.SKILL, s) }
            }

            div(className = "nav-section") { +"SLAYERS" }
            for (boss in ItemFilter.SLAYERS) {
                navItem(ctx, SkyblockItem.slayerName(boss), ItemIcons.vanilla(SLAYER_ICONS[boss] ?: "rotten_flesh"),
                    Nav.page == Page.SLAYER && Nav.slayer == boss, key = "slayer:$boss") { Nav.go(Page.SLAYER, boss = boss) }
            }
        }
        div(className = "sidebar-bottom") {
            navItem(ctx, "Settings", ItemIcons.vanilla("comparator"), Nav.page == Page.SETTINGS) { Nav.go(Page.SETTINGS) }
            val synced = PlayerData.hasData()
            val head: Any? = if (synced) PlayerData.player() else Minecraft.getInstance().player
            val name = if (synced) PlayerData.player() else Minecraft.getInstance().user.name
            div(className = "me", title = "Hypixel account settings", onClick = { Nav.go(Page.SETTINGS); ctx.rerender() }) {
                if (head != null) playerHead(head, className = "me-head")
                div(className = "me-text") {
                    div(className = "me-name") { +name }
                    div(className = "me-sub") {
                        +when {
                            PlayerData.state() == PlayerData.State.SYNCING -> "Syncing…"
                            synced -> "${PlayerData.profile()} · ${PlayerData.ago(PlayerData.syncedAt())}"
                            else -> "Not synced"
                        }
                    }
                }
                if (SkyTrackSettings.get().hypixelApiKey.isNotBlank()) {
                    span(className = classNames("me-sync", "spin" to (PlayerData.state() == PlayerData.State.SYNCING)),
                        title = "Sync now", onClick = { e -> e.stopPropagation(); ctx.sync() }) { +"⟳" }
                }
            }
        }
    }
}

private fun NodeBuilder.navItem(
    ctx: Ctx, label: String, icon: Any, selected: Boolean, key: Any? = label,
    onClose: (() -> Unit)? = null, action: () -> Unit,
) {
    div(className = classNames("nav", "active" to selected), key = key, onClick = { action(); ctx.rerender() }) {
        item(icon, decorations = false, className = "nav-icon")
        span(className = "nav-label") { +label }
        if (onClose != null) {
            span(className = "nav-close", title = "Close tab", onClick = { e ->
                e.stopPropagation(); onClose(); ctx.rerender()
            }) { +"×" }
        }
    }
}

// ---------------------------------------------------------------- top bar

private fun NodeBuilder.topBar(ctx: Ctx) {
    div(className = "topbar") {
        div(className = "topbar-left") {
            when (Nav.page) {
                Page.ITEMS -> quickLinks(ctx)
                Page.ACCESSORIES -> {
                    span(className = "page-title") { +"Accessories" }
                    span(className = "page-sub") { +"Ownership, recombobulators and prices" }
                }
                Page.SKILL -> {
                    span(className = "page-title") { +Nav.skill.displayName() }
                    span(className = "page-sub") { +"Item progression" }
                }
                Page.SLAYER -> {
                    span(className = "page-title") { +"${SkyblockItem.slayerName(Nav.slayer)} Slayer" }
                    span(className = "page-sub") { +"Items unlocked by slayer level" }
                }
                Page.DETAIL -> {
                    div(className = "pill-btn", onClick = { Nav.back(); ctx.rerender() }) { +"‹ Back" }
                    span(className = "page-title") { +(Nav.detail?.name() ?: "") }
                }
                Page.SETTINGS -> span(className = "page-title") { +"Settings" }
            }
        }
        div(className = "topbar-right") {
            if (Nav.page == Page.ITEMS) {
                val st = SkyTrackSettings.get()
                select(value = st.sort, className = "sort", onChange = {
                    st.sort = it.value; SkyTrackSettings.save(); ctx.rerender()
                }) {
                    option("path", "Upgrade path")
                    option("name", "A–Z")
                    option("rarity", "Rarity")
                    option("price", "Sell price")
                }
            }
            if (Nav.page == Page.ACCESSORIES) {
                select(value = Nav.accSort, className = "sort", onChange = { Nav.accSort = it.value; ctx.rerender() }) {
                    option("name", "A–Z")
                    option("rarity", "Rarity")
                    option("ah", "AH price")
                    option("craft", "Craft cost")
                }
            }
            if (Nav.page == Page.ITEMS || Nav.page == Page.ACCESSORIES) {
                div(className = "search") {
                    img("skytrack:icons/search.svg")
                    input(value = Nav.pageSearch, maxLength = 64, autoFocus = true, ref = ctx.searchRef,
                        placeholder = if (Nav.page == Page.ACCESSORIES) "Search accessories…  (Ctrl+F)" else "Search items…  (Ctrl+F)",
                        onChange = { Nav.pageSearch = it.value; ctx.rerender() })
                }
            }
            if (Nav.page in setOf(Page.ITEMS, Page.ACCESSORIES, Page.SKILL, Page.SLAYER)) filterButton(ctx)
            zoom(ctx)
        }
    }
}

/** Museum progress and an All / Donated / Not donated switch (shares the filter's collection choices). */
private fun NodeBuilder.museumBar(ctx: Ctx) {
    val f = Nav.filter()
    val all = Catalog.all(SkyTrackSettings.get().museumOnly).filter { it.pieces().any { p -> p.museum() != null } }
    val done = all.count { PlayerData.donated(it) }
    val pct = if (all.isEmpty()) 0 else done * 100 / all.size
    val mode = when {
        "donated" in f.collection && "not_donated" !in f.collection -> "donated"
        "not_donated" in f.collection && "donated" !in f.collection -> "not_donated"
        else -> "all"
    }
    div(className = "museum-bar") {
        span(className = "museum-title") { +"Museum" }
        segmented(value = mode, onChange = { v ->
            f.collection.remove("donated"); f.collection.remove("not_donated")
            if (v != "all") f.collection.add(v)
            ctx.rerender()
        }) {
            option("all", "All items")
            option("donated", "Donated")
            option("not_donated", "Not donated")
        }
        div(className = "museum-progress", title = "$done of ${all.size} museum entries donated") {
            div(className = "museum-fill", style = "width: $pct%") {}
        }
        span(className = "museum-count") { +"$done / ${all.size} donated · $pct%" }
    }
}

private fun NodeBuilder.quickLinks(ctx: Ctx) {
    fun scrollBy(dx: Float) {
        val el = ctx.quickRef.current ?: return
        el.scrollLeft = (el.scrollLeft + dx).coerceIn(0f, el.maxScrollLeft)
    }
    div(className = "quick-arrow", title = "Scroll left", onClick = { scrollBy(-140f) }) { +"‹" }
    div(className = "quick", ref = ctx.quickRef, onWheel = { e ->
        scrollBy(if (e.deltaY != 0f) e.deltaY else e.deltaX)
        e.preventDefault()
    }) {
        div(className = classNames("qchip", "active" to (Nav.tag == null)), key = "all",
            onClick = { Nav.tag = null; ctx.rerender() }) { +"All" }
        for (tag in Tags.ORDER) {
            div(className = classNames("qchip", "active" to (Nav.tag == tag)), key = tag,
                onClick = { Nav.tag = if (Nav.tag == tag) null else tag; ctx.rerender() }) {
                item(ItemIcons.vanilla(TAG_ICONS[tag] ?: "book"), decorations = false, className = "qchip-icon")
                +tag
            }
        }
    }
    div(className = "quick-arrow", title = "Scroll right", onClick = { scrollBy(140f) }) { +"›" }
}

private fun NodeBuilder.zoom(ctx: Ctx) {
    val st = SkyTrackSettings.get()
    div(className = "zoom") {
        div(className = "zoom-btn", title = "Zoom out", onClick = { st.stepZoom(-1); SkyTrackSettings.save(); ctx.rerender() }) { +"−" }
        span(className = "zoom-value") { +"${st.zoomPercent}%" }
        div(className = "zoom-btn", title = "Zoom in", onClick = { st.stepZoom(1); SkyTrackSettings.save(); ctx.rerender() }) { +"+" }
    }
}

// ---------------------------------------------------------------- filter popover

private fun NodeBuilder.filterButton(ctx: Ctx) {
    val f = Nav.filter()
    val active = f.count()
    div(className = "filter-wrap", ref = ctx.filterRef) {
        div(className = classNames("icon-btn", "on" to (Nav.filterOpen || active > 0)), title = "Filters",
            onClick = { Nav.filterOpen = !Nav.filterOpen; ctx.rerender() }) {
            img("skytrack:icons/filter.svg")
            if (active > 0) span(className = "badge") { +active.toString() }
        }
        if (Nav.filterOpen) popover(ctx, f)
    }
}

private fun NodeBuilder.popover(ctx: Ctx, f: ItemFilter) {
    val tiers = Catalog.all(SkyTrackSettings.get().museumOnly).map { it.tier() }
        .toSortedSet(compareBy { SkyblockItem.TIERS.indexOf(it) })
    div(className = "popover") {
        if (PlayerData.hasData()) {
            filterSection(ctx, "Collection · ${PlayerData.player()}", ItemFilter.COLLECTION, f.collection,
                { ItemFilter.collectionLabel(it) }) { if (it.contains("donated")) 0xF2CF5C else 0x55D68A }
        }
        filterSection(ctx, "Type", ItemFilter.GROUPS, f.groups, { it }) { ACCENT }
        filterSection(ctx, "Rarity", tiers.toList(), f.rarities, { Catalog.pretty(it) }) { SkyblockItem.tierColor(it) and 0xFFFFFF }
        filterSection(ctx, "Activity", Tags.ORDER, f.activities, { it }) { TAG_COLORS[it] ?: ACCENT }
        filterSection(ctx, "Slayer", ItemFilter.SLAYERS, f.slayers, { SkyblockItem.slayerName(it) }) { TAG_COLORS.getValue(Tags.SLAYER) }
        filterSection(ctx, "Game stage", ItemFilter.STAGES, f.stages, { Catalog.pretty(it) }) { ACCENT }
        div(className = "pop-foot") {
            span(className = "pop-note") {
                +when {
                    Nav.page != Page.ITEMS -> "Filters only this tab."
                    f.rarities.isEmpty() -> "Upgrades are listed after their base item."
                    else -> "Sorted A–Z while a rarity is selected."
                }
            }
            div(className = "pill-btn", onClick = { f.clear(); ctx.rerender() }) { +"Reset" }
        }
    }
}

private fun NodeBuilder.filterSection(
    ctx: Ctx, title: String, values: List<String>, selected: MutableSet<String>,
    label: (String) -> String, color: (String) -> Int,
) {
    div(className = "fsec-title") { +title }
    div(className = "fsec") {
        for (v in values) {
            val on = v in selected
            val c = color(v)
            val style = if (on) "background-color: ${hex(c, 0x66)}" else "color: ${if (c == ACCENT) "var(--dim)" else hex(c)}"
            div(className = classNames("fchip", "on" to on), key = v, style = style, onClick = {
                if (!selected.remove(v)) selected.add(v)
                ctx.rerender()
            }) { +label(v) }
        }
    }
}

// ---------------------------------------------------------------- items page

private fun NodeBuilder.itemsPage(ctx: Ctx, results: Results, prices: Boolean = false) {
    val entries = results.entries
    if (entries.isEmpty()) {
        div(className = "empty") { +(if (ItemDatabase.all().isEmpty()) ItemDatabase.status() else "No items match these filters.") }
        return
    }
    div(className = "grid") {
        for (e in entries.take(ctx.limit)) card(ctx, e, results.steps[e.key()], key = e.key(), prices = prices, mp = results.mp[e.key()])
    }
    if (entries.size > ctx.limit) div(className = "more") { +"Scroll for more…" }
}

/**
 * One card, with a right-click menu and (if enabled) the item's in-game tooltip on hover.
 * Shows the icon in a rarity-tinted bubble, name, set pieces or upgrade step, rarity, tags, type and sell price.
 */
private fun NodeBuilder.card(ctx: Ctx, e: Catalog.Entry, step: String?, key: Any?, prices: Boolean = false, mp: Accessories.Option? = null) {
    contextMenu(key = key, menu = {
        header(e.name())
        item("Open in tab") { Nav.openDetail(e); ctx.rerender() }
        item("Copy item ID") {
            val ids = e.pieces().joinToString(", ") { it.id() }
            ctx.clipboard.set(ids)
            ctx.toast.success(ids, title = "Copied item ID")
        }
        item("Copy name") { ctx.clipboard.set(e.name()); ctx.toast.success(e.name(), title = "Copied name") }
        separator()
        item("Show only ${Catalog.pretty(e.tier())}") {
            Nav.filter().rarities.clear(); Nav.filter().rarities.add(e.tier()); ctx.rerender()
        }
        e.tags().firstOrNull()?.let { t ->
            if (Nav.page == Page.ITEMS) item("Show only $t") { Nav.tag = t; ctx.rerender() }
        }
    }) {
        if (SkyTrackSettings.get().hoverTooltips) {
            tooltip(content = { LorePreview(LoreProps(e.icon().id(), e.name(), e.tierColor())) }, placement = "right", delayMs = 350) {
                cardBody(ctx, e, step, prices, mp)
            }
        } else {
            cardBody(ctx, e, step, prices, mp)
        }
    }
}

private data class LoreProps(val id: String, val name: String, val color: Int)

/** Minecraft-style tooltip with the item's lore. Only mounted while the tooltip shows, so lore loads on hover. */
private val LorePreview = component<LoreProps>("LorePreview") { p ->
    val rerender = useForceUpdate()
    useInterval(250) { if (ItemLore.get(p.id).state() == ItemLore.State.LOADING) rerender() }
    val lore = ItemLore.get(p.id)
    div(className = "lore-tip") {
        div(className = "lore-name", style = "color: ${hex(p.color)}") { +p.name }
        when (lore.state()) {
            ItemLore.State.LOADING -> div(className = "muted") { +"Loading…" }
            ItemLore.State.FAILED -> div(className = "muted") { +"No tooltip available." }
            else -> lore.lines().take(40).forEachIndexed { i, line ->
                if (line.isBlank()) div(className = "lore-gap", key = i) {}
                else div(className = "lore-line", key = i) { +line }
            }
        }
    }
}

private fun NodeBuilder.cardBody(ctx: Ctx, e: Catalog.Entry, step: String?, prices: Boolean, mp: Accessories.Option?) {
    val st = SkyTrackSettings.get()
    val synced = PlayerData.hasData()
    val ownedPieces = if (synced) PlayerData.ownedPieces(e) else 0
    val upgrade = if (synced && ownedPieces == 0) PlayerData.ownedUpgrade(e) else null
    val donated = synced && PlayerData.donated(e)
    val missing = synced && ownedPieces == 0 && upgrade == null && !donated
    div(className = classNames("card", "owned" to (ownedPieces > 0 || upgrade != null), "missing" to missing),
        onDoubleClick = { Nav.openDetail(e); ctx.rerender() }) {
        div(className = "bubble", style = "background-color: ${hex(e.tierColor(), 0x2A)}") {
            item(ItemIcons.of(e.icon()), decorations = false, className = "icon")
            if (ownedPieces > 0) {
                val full = !e.isSet() || ownedPieces == e.pieces().size
                span(className = classNames("own-badge", "partial" to !full),
                    title = if (e.isSet()) "You own $ownedPieces/${e.pieces().size} pieces" else "You own ${PlayerData.count(e.key())}") {
                    +(if (full) "✔" else "$ownedPieces")
                }
            } else if (upgrade != null) {
                span(className = "own-badge upgraded", title = "Covered: you own ${itemName(upgrade)}") { +"↑" }
            }
        }
        div(className = "card-body") {
            div(className = "card-top") {
                span(className = "card-name") { +e.name() }
                if (e.isSet()) {
                    div(className = "pieces") {
                        for (p in e.pieces().take(5)) div(
                            className = classNames("piece", "have" to (synced && PlayerData.owns(p.id())),
                                "lack" to (synced && !PlayerData.owns(p.id()))), key = p.id()) {
                            item(ItemIcons.of(p), decorations = false, className = "icon")
                        }
                    }
                } else if (step != null) {
                    span(className = "step") { +step }
                }
                if (synced && PlayerData.recombobulated(e.key())) {
                    span(className = "pill recomb", title = "Recombobulated (rarity upgraded)") { +"Recomb" }
                }
            }
            div(className = "card-row") {
                div(className = "tags") {
                    rarityPill(e.tier())
                    if (mp != null) {
                        mpBadges(mp)
                    } else if (prices) {
                        priceBadges(e.key())
                    } else {
                        for (t in e.tags().take(3)) tagPill(t)
                        if (st.showCategory) span(className = "type") { +e.type() }
                    }
                }
                if (donated) span(className = "pill donated", title = "Donated to your museum") { +"Donated" }
                if (!prices && st.showSellPrice && e.sellPrice() > 0) span(className = "pill sell") { +coins(e.sellPrice()) }
            }
        }
    }
}

/** "+8 MP", "12.3k / MP" and what to do: "Recomb 6.1M" or "AH 98k" / "Craft 40k". */
private fun NodeBuilder.mpBadges(o: Accessories.Option) {
    span(className = "pill mp-gain", title = "Magical power gained") { +"+${o.gain()} MP" }
    span(className = "pill best", title = "Coins per magical power") { +"${coins(o.perMp())} / MP" }
    span(className = classNames("pill", "recomb" to o.recomb(), "ah" to !o.recomb()),
        title = if (o.recomb()) "Recombobulator 3000 from the bazaar" else "Cheapest way to get it") {
        +"${if (o.recomb()) "Recomb" else o.via()} ${coins(o.cost())}"
    }
}

/** "AH 1.2M" and "Craft 800k" pills; the cheaper of the two is highlighted. */
private fun NodeBuilder.priceBadges(id: String) {
    val ah = Prices.ah(id)
    val craft = Prices.craft(id)
    val craftKnown = craft != null && craft.complete() && !craft.loading()
    val cheaperCraft = craftKnown && (ah.isNaN() || craft!!.total() < ah)
    when {
        !ah.isNaN() -> span(className = classNames("pill ah", "best" to !cheaperCraft), title = "Lowest BIN on the auction house") { +"AH ${coins(ah)}" }
        AuctionPrices.scanning() && !AuctionPrices.loaded() -> span(className = "pill ah") { +"AH …" }
        else -> span(className = "pill none", title = "Not listed on the auction house") { +"No BIN" }
    }
    when {
        craft == null -> {}
        craft.loading() -> span(className = "pill craft") { +"Craft …" }
        craftKnown -> span(className = classNames("pill craft", "best" to cheaperCraft), title = "Ingredients at bazaar / AH prices") { +"Craft ${coins(craft.total())}" }
        else -> span(className = "pill craft", title = "Some ingredients have no price") { +"Craft ${coins(craft.total())}+" }
    }
}

private fun NodeBuilder.unknownCard(id: String, key: Any?) {
    div(className = "card", key = key) {
        div(className = "bubble", style = "background-color: #ff6b6b22") { span(className = "q") { +"?" } }
        div(className = "card-body") {
            div(className = "card-top") { span(className = "card-name err") { +id } }
            div(className = "card-sub") { +"Unknown ID · check the spelling" }
        }
    }
}

private fun NodeBuilder.rarityPill(tier: String) {
    val c = SkyblockItem.tierColor(tier)
    span(className = "pill", style = "background-color: ${hex(c, 0x38)}; color: ${hex(c)}") { +Catalog.pretty(tier) }
}

private fun NodeBuilder.tagPill(tag: String) {
    val c = TAG_COLORS[tag] ?: 0xA3A9C2
    span(className = "pill", style = "background-color: ${hex(c, 0x24)}; color: ${hex(c)}") { +tag }
}

// ---------------------------------------------------------------- skill page

private fun NodeBuilder.skillPage(ctx: Ctx) {
    val stages = Progression.stages(Nav.skill)
    val f = Nav.filter()
    // No hand-made progression yet: show this skill's museum items, grouped by game stage.
    if (stages.all { it.itemIds().isEmpty() }) {
        val tag = SKILL_TAGS[Nav.skill]
        val st = SkyTrackSettings.get()
        val entries = Catalog.all(true).filter { e ->
            tag != null && e.tags().contains(tag) && f.test(e) && !(st.hideUnobtainable && e.pieces().all { it.hiddenByDefault() })
        }
        if (entries.isEmpty()) {
            div(className = "empty") { +"No items match these filters." }
            return
        }
        val byStage = entries.groupBy { it.gameStage() ?: "OTHER" }
        var left = ctx.limit
        (ItemFilter.STAGES + "OTHER").filter { it in byStage }.forEachIndexed { i, stage ->
            if (left <= 0) return@forEachIndexed
            val group = byStage.getValue(stage).sortedWith(compareBy<Catalog.Entry> { it.tierRank() }.thenBy { SkyblockItem.sortKey(it.name()) })
            itemGroup(ctx, i + 1, if (stage == "OTHER") "Other" else Catalog.pretty(stage), "${group.size} items", group.take(left), "stage:$stage")
            left -= group.size
        }
        if (left < 0) div(className = "more") { +"Scroll for more…" }
        return
    }
    stages.forEachIndexed { i, stage ->
        div(className = "stage", key = "stage$i") {
            div(className = "stage-head") {
                div(className = "stage-num") { +(i + 1).toString() }
                span(className = "stage-name") { +stage.name() }
                if (stage.note().isNotEmpty()) span(className = "stage-note") { +stage.note() }
            }
            // Known items must pass this tab's filter; unknown IDs always show so typos stay visible.
            val ids = stage.itemIds().filter { id -> ItemDatabase.get(id).map { f.test(Catalog.single(it)) }.orElse(true) }
            if (ids.isEmpty()) {
                div(className = "stage-empty") {
                    +(if (stage.itemIds().isEmpty()) "No items yet · add item IDs to progression/${Nav.skill.fileName()}"
                    else "All items in this stage are hidden by filters")
                }
            } else {
                div(className = "grid") {
                    for (id in ids) {
                        val item = ItemDatabase.get(id)
                        if (item.isPresent) card(ctx, Catalog.single(item.get()), null, key = id)
                        else unknownCard(id, key = id)
                    }
                }
            }
        }
    }
}

/** A numbered, titled group of cards (skill stages, slayer levels). */
private fun NodeBuilder.itemGroup(ctx: Ctx, num: Int, title: String, note: String, entries: List<Catalog.Entry>, key: String) {
    div(className = "stage", key = key) {
        div(className = "stage-head") {
            div(className = "stage-num") { +num.toString() }
            span(className = "stage-name") { +title }
            span(className = "stage-note") { +note }
        }
        div(className = "grid") {
            for (e in entries) card(ctx, e, null, key = e.key())
        }
    }
}

// ---------------------------------------------------------------- slayer page

/** Items that need this slayer, grouped by the slayer level they require. */
private fun NodeBuilder.slayerPage(ctx: Ctx) {
    val boss = Nav.slayer
    val f = Nav.filter()
    val st = SkyTrackSettings.get()
    val entries = Catalog.all(false).filter { e ->
        e.slayers().contains(boss) && f.test(e) && !(st.hideUnobtainable && e.pieces().all { it.hiddenByDefault() })
    }
    if (entries.isEmpty()) {
        div(className = "empty") { +(if (ItemDatabase.all().isEmpty()) ItemDatabase.status() else "No items match these filters.") }
        return
    }
    fun level(e: Catalog.Entry) = e.pieces().maxOf { ItemFacts.slayerLevel(it.id(), boss) }
    val byLevel = entries.groupBy { level(it) }.toSortedMap()
    val owned = if (PlayerData.hasData()) entries.count { PlayerData.ownsOrUpgraded(it) } else -1
    if (owned >= 0) div(className = "info") { +"You own $owned of ${entries.size} ${SkyblockItem.slayerName(boss)} items." }
    var n = 1
    var left = ctx.limit
    for ((lvl, group) in byLevel) {
        if (left <= 0) break
        val sorted = group.sortedWith(compareBy<Catalog.Entry> { it.tierRank() }.thenBy { SkyblockItem.sortKey(it.name()) })
        itemGroup(ctx, n++, if (lvl > 0) "${SkyblockItem.slayerName(boss)} $lvl" else "Other",
            "${sorted.size} items", sorted.take(left), "lvl:$lvl")
        left -= sorted.size
    }
    if (left < 0) div(className = "more") { +"Scroll for more…" }
}

// ---------------------------------------------------------------- accessories bar

private fun NodeBuilder.accessoryBar(ctx: Ctx) {
    val synced = PlayerData.hasData()
    if (!synced && Nav.accView != "all" && Nav.accView != "mp") Nav.accView = "all"
    // "Max" = one per family: lower tiers you'd upgrade away don't count.
    val max = Accessories.familyCount()
    div(className = "museum-bar acc-bar") {
        segmented(value = Nav.accView, onChange = { Nav.accView = it; ctx.rerender() }) {
            option("all", "All")
            if (synced) {
                option("owned", "Owned")
                option("missing", "Missing")
                option("unrecombed", "Not recombobulated")
            }
            option("mp", "Cheapest MP")
        }
        if (synced) {
            val recomb = ItemDatabase.all().count { it.category() == "ACCESSORY" && PlayerData.recombobulated(it.id()) }
            span(className = "museum-count acc-count",
                title = "Unique accessories (one per upgrade family) · magical power estimated from rarity, +1 rarity if recombobulated") {
                +"${Accessories.ownedFamilies()} / $max unique · ≈${Accessories.totalMp()} MP · $recomb recombobulated"
            }
        } else {
            span(className = "museum-count acc-count") { +"$max unique accessories · sync your account in Settings to see which you own" }
        }
        span(className = "price-status", title = "Bazaar refreshes every 5 min, AH every 30 min") {
            +"${Bazaar.status()} · ${AuctionPrices.status()}"
        }
        div(className = "pill-btn small", title = "Reload bazaar and auction prices", onClick = {
            Bazaar.refresh(); AuctionPrices.refresh(); ctx.rerender()
        }) { +"⟳ Prices" }
    }
}

// ---------------------------------------------------------------- detail page

private fun NodeBuilder.detailPage(ctx: Ctx) {
    val e = Nav.detail
    if (e == null) {
        div(className = "empty") { +"No item open." }
        return
    }
    Nav.piece = Nav.piece.coerceIn(0, e.pieces().size - 1)
    val piece = e.pieces()[Nav.piece]

    div(className = "detail-head") {
        div(className = "bubble", style = "background-color: ${hex(e.tierColor(), 0x2E)}") {
            item(ItemIcons.of(piece), decorations = false, className = "icon")
        }
        div(className = "head-text") {
            div(className = "head-title") { +e.name() }
            div(className = "head-meta") {
                rarityPill(e.tier())
                span(className = "head-type") { +e.type() }
                for (t in e.tags()) tagPill(t)
            }
        }
        div(className = "head-side") {
            if (PlayerData.hasData()) {
                val n = if (e.isSet()) PlayerData.ownedPieces(e) else PlayerData.count(e.key())
                val upgrade = if (n == 0) PlayerData.ownedUpgrade(e) else null
                when {
                    e.isSet() && n > 0 -> span(className = "pill own-pill") { +"Own $n/${e.pieces().size} pieces" }
                    n > 0 -> span(className = "pill own-pill") { +"Owned ×$n" }
                    upgrade != null -> span(className = "pill own-pill") { +"Covered by ${itemName(upgrade)}" }
                    else -> span(className = "pill miss-pill") { +"Not owned" }
                }
                if (PlayerData.donatedDirectly(e)) span(className = "pill donated") { +"Donated" }
                else PlayerData.donatedUpgrade(e)?.let { k ->
                    span(className = "pill donated", title = "Counts as donated because its upgrade is") { +"Donated via ${itemName(k)}" }
                }
            }
            if (e.sellPrice() > 0) span(className = "pill sell") { +"NPC sell  ${coins(e.sellPrice())}" }
            val stage = e.gameStage()
            if (stage != null) span(className = "pill stage-pill") { +"${Catalog.pretty(stage)} stage" }
        }
    }

    if (e.isSet()) {
        div(className = "pieces-row") {
            e.pieces().forEachIndexed { i, p ->
                div(className = classNames("piece-chip", "on" to (i == Nav.piece)), key = p.id(),
                    onClick = { Nav.piece = i; ctx.rerender() }) {
                    item(ItemIcons.of(p), decorations = false, className = "icon")
                    +p.name()
                }
            }
        }
    }

    div(className = "columns") {
        div { tooltipPanel(piece) }
        div {
            pricesPanel(ctx, piece)
            factsPanels(ctx, e, piece)
        }
    }
}

/** Lowest BIN, bazaar price and the craft cost broken down by ingredient. */
private fun NodeBuilder.pricesPanel(ctx: Ctx, piece: SkyblockItem) {
    val id = piece.id()
    val ah = Prices.ah(id)
    val ahClean = Prices.ahClean(id)
    val bz = Bazaar.get(id)
    val craft = Prices.craft(id)
    panel("Prices") {
        div(className = "price-grid") {
            priceRow("Lowest BIN", when {
                !ah.isNaN() -> coins(ah) + (AuctionPrices.get(id)?.let { "  ·  ${it.listings()} listed" } ?: "")
                AuctionPrices.scanning() -> "scanning…"
                else -> "not on the AH"
            })
            if (!ahClean.isNaN() && ahClean != ah) priceRow("Lowest BIN, not recombobulated", coins(ahClean))
            if (bz != null) {
                priceRow("Bazaar instant buy", coins(bz.buy()))
                priceRow("Bazaar instant sell", coins(bz.sell()))
            }
            if (piece.npcSellPrice() > 0) priceRow("NPC sell", coins(piece.npcSellPrice()))
        }
        when {
            craft == null -> div(className = "muted") { +"No crafting recipe." }
            craft.loading() && craft.lines().isEmpty() -> div(className = "muted") { +"Loading recipe…" }
            else -> {
                div(className = "craft-head") {
                    span { +"Craft cost" }
                    span(className = "craft-total") {
                        +(coins(craft.total()) + if (craft.complete()) "" else "+")
                    }
                }
                table(className = "costs ingredients") {
                    tbody {
                        for (line in craft.lines()) {
                            val item = ItemDatabase.get(line.id())
                            tr(key = line.id(), onClick = { e2 ->
                                if (item.isPresent) { Nav.openDetail(Catalog.single(item.get())); ctx.rerender() }
                            }) {
                                td { if (item.isPresent) item(ItemIcons.of(item.get()), decorations = false, className = "ing-icon") }
                                td(className = "ing-name") { +"${line.qty()}× ${item.map { it.name() }.orElse(Catalog.pretty(line.id()))}" }
                                td(className = "cost-amount") { +(if (line.unit().known()) coins(line.total()) else "?") }
                                td(className = "src") {
                                    +when (line.unit().source()) {
                                        Prices.Source.BAZAAR -> "BZ"
                                        Prices.Source.AUCTION -> "AH"
                                        Prices.Source.CRAFT -> "Craft"
                                        else -> "no price"
                                    }
                                }
                            }
                        }
                    }
                }
                if (!craft.complete()) div(className = "muted") { +"+ means some ingredients have no bazaar or AH price." }
            }
        }
    }
}

private fun NodeBuilder.priceRow(label: String, value: String) {
    div(className = "price-row", key = label) {
        span(className = "stat-name") { +label }
        span(className = "price-value") { +value }
    }
}

/** The item's in-game tooltip (abilities, set bonuses) from the NEU repo, with § colors. */
private fun NodeBuilder.tooltipPanel(piece: SkyblockItem) {
    val lore = ItemLore.get(piece.id())
    div(className = "panel tooltip") {
        div(className = "panel-title") {
            +"In-game tooltip"
            span { +"abilities · set bonus · stats" }
        }
        when (lore.state()) {
            ItemLore.State.LOADING -> div(className = "muted") { +"Loading tooltip…" }
            ItemLore.State.FAILED -> div(className = "muted") { +"Couldn't load the tooltip (offline, or the item isn't in the NEU repo)." }
            else -> {
                if (lore.lines().isEmpty()) div(className = "muted") { +"No tooltip text for this item." }
                lore.lines().forEachIndexed { i, line ->
                    if (line.isBlank()) div(className = "lore-gap", key = i) {}
                    else div(className = "lore-line", key = i) { +line }
                }
            }
        }
    }
}

private fun NodeBuilder.factsPanels(ctx: Ctx, e: Catalog.Entry, piece: SkyblockItem) {
    val stats = ItemFacts.stats(piece.id())
    if (stats.isNotEmpty()) panel(if (e.isSet()) "Stats · ${Catalog.pretty(piece.category())}" else "Stats") {
        div(className = "stats") {
            for (s in stats) div(className = "stat", key = s.name()) {
                span(className = "stat-name") { +s.name() }
                span(className = "stat-value", style = "color: ${hex(s.color())}") {
                    +((if (s.value() > 0) "+" else "") + number(s.value()))
                }
            }
        }
    }

    val reqs = ItemFacts.requirements(piece.id())
    if (reqs.isNotEmpty()) panel("Requirements") {
        for (r in reqs) div(className = "req") { +"• $r" }
    }

    val gems = ItemFacts.gemstoneSlots(piece.id())
    val stars = ItemFacts.starCount(piece.id())
    if (gems.isNotEmpty() || stars > 0) panel("Upgrades") {
        if (gems.isNotEmpty()) div(className = "gems") { for (g in gems) span(className = "pill gem") { +g } }
        if (stars > 0) {
            div(className = "stars") { +("✪".repeat(stars) + "  $stars star upgrades, total cost:") }
            table(className = "costs") {
                tbody {
                    for ((name, amount) in ItemFacts.starCosts(piece.id())) {
                        tr(key = name) {
                            td(className = "cost-amount") { +String.format(Locale.ROOT, "%,d", amount) }
                            td { +name }
                        }
                    }
                }
            }
        }
    }

    val chain = Catalog.chainOf(e, SkyTrackSettings.get().museumOnly)
    if (chain.isNotEmpty()) panel("Upgrade path") {
        chain.forEachIndexed { i, c ->
            val current = c.key() == e.key()
            div(className = classNames("chain-row", "current" to current), key = c.key(),
                onClick = { if (!current) { Nav.openDetail(c); ctx.rerender() } }) {
                span(className = "chain-num") { +"${i + 1}." }
                item(ItemIcons.of(c.icon()), decorations = false, className = "icon")
                span(style = "color: ${hex(c.tierColor())}") { +c.name() }
            }
        }
    }

    val m = piece.museum()
    if (m != null) panel("Museum") {
        div(className = "muted") {
            +("${Catalog.pretty(m.category())} · ${Catalog.pretty(m.gameStage())} stage" + if (e.isSet()) " · donated as a set" else "")
        }
    }
}

private fun NodeBuilder.panel(title: String, body: NodeBuilder.() -> Unit) {
    div(className = "panel", key = title) {
        div(className = "panel-title") { +title }
        body()
    }
}

// ---------------------------------------------------------------- settings page

private fun NodeBuilder.settingsPage(ctx: Ctx) {
    val st = SkyTrackSettings.get()
    div(className = "settings") {
        hypixelSettings(ctx)
        div(className = "settings-head") { +"Items" }
        toggle(ctx, "Museum items only", "Only list items that can be donated to the museum.", st.museumOnly) { st.museumOnly = it }
        toggle(ctx, "Hide unobtainable items", "Hides admin, preview and unobtainable entries.", st.hideUnobtainable) { st.hideUnobtainable = it }

        div(className = "settings-head") { +"Cards" }
        toggle(ctx, "Tooltip on hover", "Shows the item's in-game tooltip when you hover a card.", st.hoverTooltips) { st.hoverTooltips = it }
        toggle(ctx, "Show NPC sell price", "Shows what an NPC pays for each item on its card.", st.showSellPrice) { st.showSellPrice = it }
        toggle(ctx, "Show item type", "Shows the type (Sword, Armor Set...) after the tags when there's room.", st.showCategory) { st.showCategory = it }

        div(className = "settings-head") { +"Window" }
        div(className = "setting") {
            div(className = "setting-text") {
                div(className = "setting-title") { +"Zoom" }
                div(className = "setting-desc") { +"Size of the window. 100% looks like GUI scale 2." }
            }
            segmented(value = st.zoomPercent.toString(), onChange = {
                st.zoomPercent = it.toInt(); SkyTrackSettings.save(); ctx.rerender()
            }) {
                for (z in SkyTrackSettings.ZOOM_STEPS) option(z.toString(), "$z%")
            }
        }
        toggle(ctx, "Blur background", "Blurs the game behind the window.", st.blurBackground) { st.blurBackground = it }
        toggle(ctx, "Minecraft font", "Uses the blocky vanilla font instead of Inter.", st.minecraftFont) { st.minecraftFont = it }

        div(className = "info") { +"Item data: ${ItemDatabase.status()} · refreshed from the Hypixel API every 24 hours." }
        div(className = "info") { +"Tooltips (abilities, set bonuses) come from the NotEnoughUpdates item repo." }
    }
}

/** API key, account, profile and sync status for marking owned / donated items. */
private fun NodeBuilder.hypixelSettings(ctx: Ctx) {
    val st = SkyTrackSettings.get()
    val syncing = PlayerData.state() == PlayerData.State.SYNCING
    div(className = "settings-head") { +"Hypixel account" }
    div(className = "setting") {
        div(className = "setting-text") {
            div(className = "setting-title") { +"API key" }
            div(className = "setting-desc") { +"Your personal key from developer.hypixel.net. Stored only in config/skytrack." }
        }
        input(type = "password", value = st.hypixelApiKey, placeholder = "Paste key…", className = "field",
            onChange = { st.hypixelApiKey = it.value.trim(); SkyTrackSettings.save(); ctx.rerender() })
    }
    div(className = "setting") {
        div(className = "setting-text") {
            div(className = "setting-title") { +"Player" }
            div(className = "setting-desc") { +"Minecraft name or UUID to sync. Leave empty for the account you're logged in with." }
        }
        input(value = st.playerName, placeholder = Minecraft.getInstance().user.name, maxLength = 36, className = "field",
            onChange = { st.playerName = it.value.trim(); SkyTrackSettings.save(); ctx.rerender() })
    }
    div(className = "setting") {
        div(className = "setting-text") {
            div(className = "setting-title") { +"Profile" }
            div(className = "setting-desc") { +"Which SkyBlock profile to read. The list fills in after the first sync." }
        }
        select(value = st.profileName.ifBlank { "@active" }, className = "field", onChange = {
            st.profileName = if (it.value == "@active") "" else it.value; SkyTrackSettings.save(); ctx.rerender()
        }) {
            option("@active", "Active profile")
            for (p in PlayerData.profiles()) option(p, p)
        }
    }
    toggle(ctx, "Sync when opened", "Refreshes your data when you open SkyTrack, at most every 10 minutes.", st.autoSync) { st.autoSync = it }
    div(className = "sync-row") {
        button(className = "primary-btn", disabled = syncing || st.hypixelApiKey.isBlank(), onClick = { ctx.sync() }) {
            +(if (syncing) "Syncing…" else "Sync now")
        }
        span(className = "sync-status") {
            +when {
                syncing -> "Reading inventories, storage and museum…"
                PlayerData.error().isNotEmpty() -> "§c" + PlayerData.error()
                PlayerData.hasData() -> "${PlayerData.player()} (${PlayerData.profile()}) · ${PlayerData.ownedCount()} item types owned · " +
                    (if (PlayerData.museumAvailable()) "${PlayerData.donatedCount()} donated" else "museum API off") +
                    " · ${PlayerData.ago(PlayerData.syncedAt())}"
                st.hypixelApiKey.isBlank() -> "Add an API key to mark the items you own."
                else -> "Not synced yet."
            }
        }
    }
    div(className = "info") {
        +"Needs the profile's Inventory API (and Museum API) turned on in SkyBlock → Settings → API Settings. Read-only: nothing is done in game."
    }
}

private fun NodeBuilder.toggle(ctx: Ctx, title: String, desc: String, on: Boolean, set: (Boolean) -> Unit) {
    div(className = "setting", key = title) {
        div(className = "setting-text") {
            div(className = "setting-title") { +title }
            div(className = "setting-desc") { +desc }
        }
        switch(checked = on, onChange = { set(it.checked); SkyTrackSettings.save(); ctx.rerender() })
    }
}

// ---------------------------------------------------------------- formatting

/** RGB (alpha bits ignored) as a CSS hex color, optionally with an alpha byte. */
private fun hex(rgb: Int, alpha: Int? = null): String =
    if (alpha == null) String.format(Locale.ROOT, "#%06x", rgb and 0xFFFFFF)
    else String.format(Locale.ROOT, "#%06x%02x", rgb and 0xFFFFFF, alpha and 0xFF)

/** 950 -> "950", 12_500 -> "12.5k", 3_000_000 -> "3M". */
private fun coins(v: Double): String = when {
    v < 1_000 -> v.toLong().toString()
    v < 1_000_000 -> trim(v / 1_000) + "k"
    v < 1_000_000_000 -> trim(v / 1_000_000) + "M"
    else -> trim(v / 1_000_000_000) + "B"
}

private fun trim(v: Double): String = String.format(Locale.ROOT, "%.1f", v).removeSuffix(".0")

private fun number(v: Double): String = if (v == Math.rint(v)) v.toLong().toString() else trim(v)
