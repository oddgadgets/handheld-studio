package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.graphics.vector.ImageVector

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/** One sideways-scrolling row of palettes; tapping one recolors the album right away. */
@Composable
fun PaletteStrip(vm: CamViewModel, picked: Int = vm.paletteIndex, /** First: what it is in its own colours, -1. */ own: Boolean = false, onPick: (Int) -> Unit = { vm.washPalette(it) }) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (own && picked < 0) "Own colors" else "Palette: ${vm.palettes.getOrElse(picked) { vm.palette }.name}", style = MaterialTheme.typography.titleSmall)
        val order = (if (own) listOf(-1) else emptyList()) + vm.paletteOrder
        PaletteTiles(order.map { if (it < 0) "Own colors" to null else vm.palettes[it].let { p -> p.short to p.colors } }, order.indexOf(picked)) { vm.sfx(Sfx.CLICK); onPick(order[it]) }
    }
}

/** Someone's palette, pasted: from Handheld Studio's own Share, Lospec or gb-printer-web. */
@Composable
private fun AddPalette(vm: CamViewModel, onDone: () -> Unit) {
    var text by remember { mutableStateOf("") }; var flip by remember { mutableStateOf(false) }
    val got = remember(text, flip) { Palettes.read(text)?.let { if (flip) it.copy(colors = it.colors.reversed()) else it } }
    val ctx = androidx.compose.ui.platform.LocalContext.current; val scope = androidx.compose.runtime.rememberCoroutineScope()
    var fetching by remember { mutableStateOf(false) }; var note by remember { mutableStateOf<String?>(null) }; var linked by remember { mutableStateOf<String?>(null) }
    // A palette file: .hex, .pal, .gpl or any text with its colors.
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) scope.launch { text = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(u)?.use { it.readBytes().take(8000).toByteArray().decodeToString() } }.getOrNull() }.orEmpty()
            note = if (Palettes.read(text) == null) "That file doesn't have four colors." else null } }
    // A Lospec page's link: its .hex, fetched only when asked.
    val lospec = remember(text) { if (got == null) Palettes.lospecHex(text) else null }
    AppDialog(onDismissRequest = onDone, title = { Text("Add a palette") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Paste its four colors, like #E0F8D0, or a Lospec link.", style = MaterialTheme.typography.bodySmall)
            AppTextField(text, { text = it.take(2000); note = null }, singleLine = false)
            ChipRow {
                if (lospec != null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = !fetching, onClick = {
                    vm.sfx(Sfx.CLICK); fetching = true
                    scope.launch {
                        val hex = withContext(Dispatchers.IO) { runCatching { (java.net.URL(lospec).openConnection() as java.net.HttpURLConnection).run {
                            connectTimeout = 8000; readTimeout = 8000; inputStream.use { it.readBytes().take(8000).toByteArray().decodeToString() } } }.getOrNull() }
                        fetching = false
                        if (hex != null && Palettes.read(hex) != null) { linked = Palettes.lospecName(text); text = hex; note = null } else note = if (hex == null) "Couldn't reach Lospec." else "That palette doesn't have four colors."
                    }
                }) { GbIcon(Icons.Default.Download); Text(if (fetching) "Getting it…" else "Get from Lospec") }
                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); pick.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.FolderOpen); Text("Open a file…") }
            }
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Row(Modifier.fillMaxWidth().height(32.dp).clip(pxShape(6.dp)).border(1.dp, MaterialTheme.colorScheme.outline, pxShape(6.dp))) {
                got?.colors?.forEach { c -> Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF000000 or c.toLong()))) } }
            PxChip(flip, { vm.sfx(Sfx.CLICK); flip = !flip }, { Text("Light and dark swapped") })
        }
    }, confirmButton = { AppButton(shape = btnShape(), enabled = got != null, onClick = { got?.let { vm.addPalette(if (it.name.isBlank() && linked != null) it.copy(name = linked!!) else it) }; onDone() }) { Text("Add") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = onDone) { Text("Cancel") } })
}

/** A sideways row of palettes by name; one without colours (Own colors, Same as photo) is just its name. */
@Composable
internal fun PaletteTiles(items: List<Pair<String, List<Int>?>>, picked: Int, onPick: (Int) -> Unit) {
    ScrollRow(gap = 8.dp) {
        // The first one picked from elsewhere (a stamp in its own colours): back to the start, where it is.
        LocalRowStart.current?.let { row -> LaunchedEffect(picked == 0) { if (picked == 0) row.state.animateScrollTo(0) } }
        items.forEachIndexed { i, (name, colors) ->
            val sel = i == picked
            Column(
                Modifier.chosen(sel)
                    .clip(pxShape(10.dp))
                    .border(if (sel) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), pxShape(10.dp))
                    .clickable { onPick(i) }
                    .padding(6.dp)
                    // As wide as its longest word.
                    .width(IntrinsicSize.Min).widthIn(76.dp, 120.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Outlined so a swatch the same colour as the background still shows.
                if (colors != null) Row(Modifier.fillMaxWidth().height(18.dp).clip(pxShape(4.dp)).border(1.dp, MaterialTheme.colorScheme.outline, pxShape(4.dp))) {
                    colors.forEach { c -> Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF000000 or c.toLong()))) }
                } else Box(Modifier.height(18.dp))
                Text(name, style = MaterialTheme.typography.labelSmall, maxLines = 2, minLines = 2, own = name == ScreenKind.LIGHT.chip,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

private enum class SettingsPage(val title: String, val summary: String, val icon: ImageVector) {
    /** First, so it's found by someone who can't read the rest; its line says the language in use. */
    LANGUAGE("Language", "", Icons.Default.Language),
    LOOK("Look", "Theme, screen, intro", Icons.Default.Tv),
    PICTURES("Palettes", "Make your own colors", Icons.Default.Palette),
    /** Not a page: opens printer setup straight away. Near the top: printing is one of the main things it does. */
    PRINTERS("Printers", "Set up and calibrate", Icons.Default.Print),
    SOUND("Sound & feel", "Sounds and haptics", Icons.Default.GraphicEq),
    EFFECTS("Effects", "What every action looks like", Icons.Default.AutoAwesome),
    PHOTOS("Photos & library", "Bin, color sets, phone", Icons.Default.PhotoLibrary),
    CARTRIDGE("Cartridge", "Reading and the reader", CartridgeIcon),
    /** Listed once LSDj's game file was opened ([CamViewModel.songsUnlocked]). */
    SONGS("Songs", "LSDj, Mario Paint", Icons.Default.LibraryMusic),
    STEREO("3D", "3D camera and photos", Icons.Default.ViewInAr),
    ABOUT("About", "Updates, backup, credits", Icons.Default.Info);
    /** Its colour in the 3DS theme: the list's icons and the page's rows, as its settings screens colour each part. */
    val ctrTint get() = when (this) {
        LANGUAGE -> Color(0xFF4A90D9); LOOK -> Color(0xFFF59A23); SOUND -> Color(0xFFD45AB0); EFFECTS -> Color(0xFF8AC43A); PICTURES -> Color(0xFFE8504A)
        PHOTOS -> Color(0xFFE0A030); PRINTERS -> Color(0xFF2AA6E0); CARTRIDGE -> Color(0xFF3DB8A8); SONGS -> Color(0xFFB06FE0); STEREO -> Color(0xFF8A6FE0); ABOUT -> Color(0xFF7A86A0)
    }
}

/** The colour a settings row's icon takes (3DS theme: its page's; else the text colour). */
private val LocalRowTint = androidx.compose.runtime.compositionLocalOf<Color?> { null }

/** Set-once options, grouped by what they affect. Things you see change (palette, frame, print darkness, camera levels) stay where you see them. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsScreen(
    vm: CamViewModel,
    /** Where effect previews start from (the root's tile centres, as the grids fill them). */
    centers: MutableMap<Int, androidx.compose.ui.geometry.Offset>,
    onMenu: () -> Unit,
    onEditColor: (Int) -> Unit,
    onPrinters: () -> Unit,
) {
    val askNotify = rememberAskNotify()
    val page = vm.settingsPage?.let { n -> SettingsPage.entries.firstOrNull { it.name == n } }
    androidx.activity.compose.BackHandler(page != null) { vm.openSettings(null) }
    val context = LocalContext.current
    val updater = remember { Updater.get(context) }
    val auto by updater.automatic.collectAsState()
    val update by updater.status.collectAsState()
    val ctrTab = LocalCtrLook.current && page != null
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { BarTitle(vm, page?.title ?: Page.SETTINGS.label, mirror = page == null) },
                // The main page has the menu like every other page; a back arrow only inside a settings page.
                navigationIcon = {
                    if (page != null && !LocalCtrLook.current) AppIconButton("Back", onClick = { vm.openSettings(null) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }
                    else if (!vm.menuRight) NavButton(vm, onMenu)
                },
                actions = { if (page == null && vm.menuRight) NavButton(vm, onMenu) },
                modifier = Modifier.gridCover().barEdge(),
                colors = gbBarColors(vm.gbTheme),
            )
        },
    ) { pad -> androidx.compose.runtime.CompositionLocalProvider(LocalRowTint provides page?.ctrTint?.takeIf { LocalCtrLook.current }) {
        Column(Modifier.padding(pad).fillMaxSize()) {
            val current = page
            if (current == null) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    // 3DS: each a big pill on the grey page, as its System Settings lists them.
                    val ctr = LocalCtrLook.current
                    if (ctr) androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
                    // The plain look has one effect (plugging in): it sits with the haptics instead of on a page of its own.
                    SettingsPage.entries.filter { (it != SettingsPage.SONGS || vm.songsUnlocked) && (it != SettingsPage.EFFECTS || vm.gbMode) }.forEach { pg ->
                        fun go() { vm.sfx(Sfx.CLICK); if (pg == SettingsPage.PRINTERS) onPrinters() else vm.openSettings(pg.name) }
                        Row(
                            Modifier.fillMaxWidth().then(if (ctr) with(CtrControls) { Modifier.padding(horizontal = 14.dp, vertical = 5.dp).buildBounce().pressPill(false) { go() } } else Modifier.clickable { go() }).padding(horizontal = 16.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.runtime.CompositionLocalProvider(LocalRowTint provides if (ctr) pg.ctrTint else null) { RowIcon(pg.icon) }
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(pg.title, style = MaterialTheme.typography.titleMedium)
                                if (pg == SettingsPage.LANGUAGE) Text("${vm.language.flag} ${tr(vm.language.label)}", style = MaterialTheme.typography.bodySmall, own = true)
                                else Text(if (pg == SettingsPage.SOUND && !vm.gbMode) "Haptics, plugging in" else pg.summary, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(">", style = MaterialTheme.typography.titleMedium)
                        }
                        if (!ctr) HorizontalDivider()
                    }
                }
                return@Column
            }
            if (current == SettingsPage.PICTURES) { SavedPreview(vm); HorizontalDivider() }
            Column(
                // The last one can be scrolled clear of the Back tab.
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp).padding(bottom = if (ctrTab) 52.dp else 0.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (current) {
                    SettingsPage.PICTURES -> {
                        Text("Colors", style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            vm.palette.colors.forEachIndexed { slot, c ->
                                Box(
                                    Modifier.padding(end = 6.dp).size(32.dp).clip(pxShape(6.dp))
                                        .background(Color(0xFF000000 or c.toLong()))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, pxShape(6.dp))
                                        .clickable(onClickLabel = tr("Change color ${slot + 1}")) { onEditColor(slot) }.semantics { contentDescription = tr("Color ${slot + 1}") },
                                )
                            }
                        }
                        val ctx = LocalContext.current; var adding by remember { mutableStateOf(false) }
                        if (adding) AddPalette(vm) { adding = false }
                        ChipRow {
                            PxChip(false, { vm.sfx(Sfx.OPEN); adding = true }, { Text("Add…") }, icon = Icons.Default.Add)
                            PxChip(false, { vm.sfx(Sfx.CLICK); shareText(ctx, Palettes.text(vm.palette)) }, { Text("Share") }, icon = Icons.Default.Share)
                            if (!vm.isSaved(vm.palette)) PxChip(false, { vm.saveCurrentPalette() }, { Text("Keep as my palette") })
                            else PxChip(false, { vm.sfx(Sfx.CLICK); vm.deleteSavedPalette(vm.palette) }, { Text("Remove ${vm.palette.name}") })
                        }
                        // A new one: the row opens again, scrolled to it.
                        key(vm.savedPalettes.size) { PaletteStrip(vm) }
                    }
                    SettingsPage.PRINTERS -> {}
                    // One under the other, so all of them show at once.
                    SettingsPage.LANGUAGE -> Language.entries.forEach { l -> PxChip(vm.language == l, { vm.pickLanguage(l) }, label = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Text(l.flag, Modifier.clearAndSetSemantics { }); Text(l.label) } }) }
                    SettingsPage.LOOK -> {
                        Group(vm, if (vm.gbMode || vm.retroShown) "Theme" else "Menu", if (vm.gbMode || vm.retroShown) Icons.Default.Palette else Icons.Default.Menu) {
                            if (vm.retroShown) Spot(vm, "retro") { SettingRow("Retro mode", icon = Icons.Default.VideogameAsset, subtitle = null) { PxSwitch(vm.gbMode, { vm.switchGbMode() }) } }
                            // Each unlocked console's colours; Game Boy = the palette.
                            if (vm.unlocked.size > 1 || vm.unlocked.any { it != IntroStyle.DMG }) Spot(vm, "theme") {
                                Column {
                                    SettingRow("Theme", icon = Icons.Default.Palette, subtitle = null) {}
                                    ChipRow { (listOf(IntroStyle.DMG) + vm.unlocked.filter { it != IntroStyle.DMG }.sortedBy { it.ordinal }).forEach { t ->
                                        PxChip(vm.theme == t, { vm.pickTheme(t) }, label = { Text(t.label) }, modifier = Modifier.chosen(vm.theme == t)) } }
                                }
                            }
                            if (vm.ctrLook) Column {
                                SettingRow("Dark mode", icon = Icons.Default.DarkMode, subtitle = null) {}
                                ChipRow { CtrDark.entries.forEach { d -> PxChip(vm.ctrDark == d, { vm.pickCtrDark(d) }, label = { Text(d.label) }, modifier = Modifier.chosen(vm.ctrDark == d)) } }
                            }
                            // Only the pixel themes draw the grid; Player and 3DS have their own page.
                            if (vm.gbMode && !vm.playerLook && !vm.ctrLook) SettingRow("Screen grid", icon = Icons.Default.GridOn, subtitle = null) { PxSwitch(vm.gbGrid, { vm.toggleGbGrid() }) }
                            // The Player's TV: one of the screen patterns the other looks already have (consoleGrid).
                            if (vm.playerLook) Column {
                                SettingRow("CRT", icon = Icons.Default.Tv, subtitle = null) {}
                                ChipRow { TvScreen.entries.forEach { s -> PxChip(vm.tvScreen == s, { vm.pickTvScreen(s) }, label = { Text(s.label) }, modifier = Modifier.chosen(vm.tvScreen == s)) } }
                            }
                            // The camera's own lettering and Mario Paint's, once read off a cartridge or game file.
                            if (vm.gbMode && !vm.playerLook && !vm.ctrLook && vm.gameFonts.isNotEmpty()) Column {
                                SettingRow("Font", icon = Icons.Default.TextFields, subtitle = "Letters from your games, still a try-out") {}
                                ChipRow {
                                    PxChip(vm.cameraFont == null, { vm.pickCameraFont(null) }, label = { Text("Theme") }, modifier = Modifier.chosen(vm.cameraFont == null))
                                    vm.gameFonts.forEach { (n, _) -> PxChip(vm.cameraFont == n, { vm.pickCameraFont(n) }, label = { Text(n) }, modifier = Modifier.chosen(vm.cameraFont == n)) }
                                }
                            }
                            // Player's: the GameCube's own, out of its IPL.bin.
                            if (vm.playerLook) { val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.useCubeFont(u) }
                                SettingRow("GameCube font", icon = Icons.Default.TextFields, subtitle = "From your own IPL.bin".takeIf { vm.cubeFont == null }) {
                                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { if (vm.cubeFont != null) vm.forgetCubeFont() else { vm.sfx(Sfx.CLICK); pick.launch(arrayOf("*/*")) } }) { Text(if (vm.cubeFont == null) "Add…" else "Remove") } } }
                            // All capitals in the pixel font are hard to read at length: the phone's own letters for all but titles.
                            if (vm.gbMode && !vm.playerLook && !vm.ctrLook) SettingRow("Plain letters", icon = Icons.Default.TextFields, subtitle = "Easier to read") { PxSwitch(vm.plainLetters, { vm.togglePlainLetters() }) }
                            // Super and Player have their menu along the bottom: no side to pick.
                            if (!vm.docked) SettingRow("Menu on the right", icon = Icons.Default.Menu, subtitle = null) { PxSwitch(vm.menuRight, { vm.toggleMenuSide() }) }
                        }
                        Group(vm, "Intro", Icons.Default.PlayCircle) {
                            // One switch in both modes: Retro mode plays the theme's console's intro, plain mode its own splash.
                            val introOn = if (vm.gbMode) vm.introWanted else vm.plainIntro
                            SettingRow("Intro", icon = Icons.Default.Movie, subtitle = if (vm.gbMode) vm.theme.label else null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (introOn) AppTextButton(shape = btnShape(), onClick = { vm.playIntro() }) { Text("Play") }
                                    PxSwitch(introOn, { if (vm.gbMode) vm.toggleIntro() else vm.togglePlainIntro() })
                                }
                            }
                            if (vm.gbMode && vm.introStyle != IntroStyle.OFF) SettingRow("Height", icon = Icons.Default.UnfoldMore, subtitle = null) {}
                            if (vm.gbMode && vm.introStyle != IntroStyle.OFF) ChipRow { IntroPlace.entries.forEach { p -> PxChip(vm.introPlace == p, { vm.pickIntroPlace(p) }, label = { Text(p.label) }) } }
                            if (vm.gbMode && vm.introStyle == IntroStyle.DMG) SettingRow("Intro in palette colors", icon = Icons.Default.Palette, subtitle = null) {
                                PxSwitch(vm.introPalette, { vm.toggleIntroPalette() })
                            }
                            if (vm.gbMode && vm.introStyle != IntroStyle.OFF) AppTextField(
                                value = vm.introText, onValueChange = { vm.updateIntroText(it) }, singleLine = true,
                                label = { Text("Name in the intro") }, supportingText = { Text("Up to 16 letters") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (vm.gbMode && vm.introStyle != IntroStyle.OFF) AppTextField(
                                value = vm.introSub, onValueChange = { vm.updateIntroSub(it) }, singleLine = true,
                                label = { Text("Small line below (optional)") }, modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    SettingsPage.SOUND -> {
                        if (vm.gbMode) Group(vm, "Sounds", Icons.Default.MusicNote) {
                            if (vm.gbMode) SettingRow("Sounds", icon = androidx.compose.material.icons.Icons.Default.MusicNote, subtitle = null) { PxSwitch(vm.gbSounds, { vm.toggleGbSounds() }) }
                            if (vm.gbMode && vm.gbSounds && (vm.playerOpen || IntroStyle.CTR in vm.unlocked)) SettingRow("Menu music", icon = Icons.Default.MusicNote, subtitle = "Player and Dual themes") {
                                PxSwitch(vm.menuMusic, { vm.toggleMenuMusic() })
                            }
                            if (vm.gbMode && vm.gbSounds) SettingRow("Sounds in silent mode", icon = Icons.Default.MusicNote, subtitle = null) {
                                PxSwitch(vm.soundsInSilent, { vm.toggleSoundsInSilent() })
                            }
                            if (vm.gbMode && vm.gbSounds) SettingRow("Four sound channels", icon = Icons.Default.MusicNote, subtitle = null) {
                                PxSwitch(vm.gbChannels, { vm.toggleGbChannels() })
                            }
                        }
                        Group(vm, "Feel", Icons.Default.Vibration) {
                            SettingRow("Haptics", icon = Icons.Default.Vibration, subtitle = null) { PxSwitch(vm.haptics, { vm.toggleHaptics() }) }
                            if (!vm.gbMode) {
                                var plugs by remember { mutableIntStateOf(0) }
                                Text("Plugging in", style = MaterialTheme.typography.titleSmall)
                                ChipRow { PlugLook.shown.filter { !it.overlay }.forEach { l ->
                                    PxChip(vm.plugLook == l || (l == PlugLook.BUMP && vm.plugLook.overlay), { vm.pickPlugLook(l); plugs++ }, { Text(l.label) }) } }
                                if (plugs > 0 && vm.plugLook != PlugLook.OFF) androidx.compose.runtime.key(plugs) { PlugPreview(vm) }
                            }
                        }
                    }
                    SettingsPage.EFFECTS -> {
                        if (vm.gbMode) ChipRow {
                            if (vm.fxPicked) PxChip(false, { vm.clearFxPicks() }, { Text("Use ${vm.theme.label} for all") })
                            // One tap for someone in a hurry (many songs or photos in a row): nothing plays, messages come at once.
                            PxChip(false, { vm.allFxOff() }, { Text("All off") }, icon = Icons.Default.Speed)
                        }
                        Group(vm, "Plugging in and reading", CartridgeIcon) {
                            var plugs by remember { mutableIntStateOf(0) }
                            Text("Plugging in", style = MaterialTheme.typography.titleSmall)
                            if (vm.gbMode) FxRow(vm, vm.plugFx, PlugLook.shown, { it.label }) { vm.pickPlugLook(it); plugs++ }
                            else ChipRow {
                                PlugLook.shown.filter { !it.overlay }.forEach { l ->
                                    PxChip(vm.plugLook == l || (l == PlugLook.BUMP && vm.plugLook.overlay), { vm.pickPlugLook(l); plugs++ }, { Text(l.label) })
                                }
                            }
                            if (plugs > 0 && vm.plugLook != PlugLook.OFF) androidx.compose.runtime.key(plugs) { PlugPreview(vm) }
                            if (vm.gbMode) Text("Photos appear while reading", style = MaterialTheme.typography.titleSmall)
                            var replay by remember { mutableIntStateOf(0) }
                            var trying by remember { androidx.compose.runtime.mutableStateOf<LoadEffect?>(null) }
                            if (vm.gbMode) FxRow(vm, vm.loadFx, LoadEffect.choicesFor(vm.playerLook, vm.ctrLook, vm.turnsLook), { it.label }) { vm.pickLoadEffect(it); trying = vm.loadEffect; replay++ }
                            if (vm.gbMode) Text("Opening a backup", style = MaterialTheme.typography.titleSmall)
                            if (vm.gbMode) ChipRow {
                                (listOf(-1 to "Same as reading", -2 to "Off") + LoadEffect.choicesFor(vm.playerLook, vm.ctrLook, vm.turnsLook).map { it.ordinal to it.label }).forEach { (n, l) ->
                                    PxChip(vm.backupEffectNow == n, { vm.pickBackupEffect(n); trying = when (n) { -1 -> vm.loadEffect; -2 -> null; else -> LoadEffect.entries.getOrNull(n) }; replay++ }, { Text(l) })
                                }
                            }
                            // A preview of what was picked last, on your photo (see [CamViewModel.effectPhoto]).
                            val sample = remember(replay) { vm.effectPhoto }
                            val picked = trying
                            if (vm.gbMode && picked != null) {
                                // Random modes show a different effect each time, and say which one it was.
                                val shown = remember(replay) { if (picked.random) LoadEffect.playableFor(vm.playerLook, vm.ctrLook, vm.turnsLook).random() else picked }
                                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(0.33f).clickable { replay++ }) {
                                    androidx.compose.runtime.key(replay) { LiveThumb(sample.index, sample, vm.palette, shown, vm::loadSound) }
                                }
                                Text(if (picked.random) "${shown.label}. Tap the photo for another." else "Tap the photo to play it again.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (vm.gbMode) Group(vm, "Deleting and recovering", Icons.Default.Delete) {
                            // Your photo goes (or comes back) the way that was picked last.
                            var plays by remember { mutableIntStateOf(0) }
                            var last by remember { androidx.compose.runtime.mutableStateOf<(() -> Unit)?>(null) }
                            fun play(off: Boolean, show: () -> Unit) { vm.sfx(Sfx.CLICK); last = if (off) null else show; plays++ }
                            val at = CameraSave.ERASE_PREVIEW
                            Text("Deleting photos", style = MaterialTheme.typography.titleSmall)
                            FxRow(vm, vm.deleteFx, DeleteLook.shownIn(!vm.playerLook && !vm.ctrLook, vm.turnsLook), { it.labelIn(vm.playerLook) }) { vm.pickDeleteLook(it); play(vm.deleteLook == DeleteLook.OFF) { vm.previewDelete(at) } }
                            Text("Deleting forever", style = MaterialTheme.typography.titleSmall)
                            FxRow(vm, vm.eraseFx, EraseLook.shownIn(!vm.playerLook && !vm.ctrLook, vm.turnsLook), { it.labelIn(vm.playerLook) }) { vm.pickEraseLook(it); play(vm.eraseLook == EraseLook.OFF) { vm.previewErase(at) } }
                            Text("Recovering", style = MaterialTheme.typography.titleSmall)
                            FxRow(vm, vm.reviveFx, ReviveLook.shown, { it.label }) { vm.pickReviveLook(it); play(vm.reviveLook == ReviveLook.OFF) { vm.previewRevive(at) } }
                            if (last != null) {
                                val sample = remember { vm.effectPhoto.let { CameraSave.Photo(at, -1, it.width, it.height, it.pixels, deleted = false, empty = false, color = it.color) } }
                                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(0.33f)) {
                                    GridThumb(vm, sample, false, { androidx.compose.ui.geometry.Offset.Zero }, { centers.place(at, it) }, null) { plays++ }
                                }
                                LaunchedEffect(plays) { kotlinx.coroutines.delay(500); last?.invoke() }
                            }
                        }
                        var moveAt by remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
                        var sendAt by remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                        if (vm.gbMode) Group(vm, "Moving photos", Icons.Default.PhotoLibrary) {
                            if (vm.gbMode) Text("Sending photos", style = MaterialTheme.typography.titleSmall)
                            // Picking an effect plays it on your photo, starting from the row you tapped.
                            if (vm.gbMode) FxRow(vm, vm.sendFx, SendLook.shownIn(vm.playerLook), { it.labelIn(vm.playerLook) }, Modifier.onGloballyPositioned { sendAt = it.boundsInRoot().center }) {
                                vm.pickSendLook(it); centers[CameraSave.PREVIEW] = sendAt - androidx.compose.ui.geometry.Offset(vm.pageShift, 0f); vm.previewSend()
                            }
                            if (vm.sendLookNow == SendLook.FULL || vm.sendLookNow == SendLook.SHORT) {
                                Text("Several at once", style = MaterialTheme.typography.titleSmall)
                                FxRow(vm, vm.bundleFx, BundleLook.entries, { it.label }) {
                                    vm.pickBundleLook(it); centers[CameraSave.PREVIEW] = sendAt - androidx.compose.ui.geometry.Offset(vm.pageShift, 0f); vm.previewBundle()
                                }
                            }
                            if (vm.gbMode && (vm.sendLookNow == SendLook.FULL || vm.sendLookNow == SendLook.SHORT)) SettingRow("Hops into the cartridge", icon = Icons.Default.Mail, subtitle = null) {
                                PxSwitch(vm.sendHop, { vm.toggleSendHop(); centers[CameraSave.PREVIEW] = sendAt - androidx.compose.ui.geometry.Offset(vm.pageShift, 0f); vm.previewCart() })
                            }
                            fun playMove() {
                                for (k in 0 until 4) centers[CameraSave.PREVIEW - k] = androidx.compose.ui.geometry.Offset(moveAt.left + moveAt.width * (k * 2 + 1) / 8f, moveAt.top)
                                vm.previewMove()
                            }
                            run { Text("Move all", style = MaterialTheme.typography.titleSmall)
                            ChipRow(Modifier.onGloballyPositioned { moveAt = it.boundsInRoot() }) {
                                listOf(true to "Truck", false to "Same as sending").forEach { (on, l) -> PxChip(vm.moveTruck == on, {
                                    vm.sfx(Sfx.CLICK); vm.pickMoveTruck(on)
                                    playMove()
                                }, { Text(l) }) }
                            }
                            if (vm.moveTruck) {
                                Text("Truck sign", style = MaterialTheme.typography.titleSmall)
                                ChipRow(Modifier.onGloballyPositioned { moveAt = it.boundsInRoot() }) {
                                    TruckSign.entries.forEach { l -> PxChip(vm.truckSign == l, { vm.sfx(Sfx.CLICK); vm.pickTruckSign(l); playMove() }, { Text(l.label) }) }
                                }
                            } }
                            // Sending, combining and merging to the library all open the menu and land on Library (or fly out the side).
                            // With a dock things always land on its button; the side menu's options don't apply.
                            if (vm.gbMode && !vm.docked) SettingRow("Land on Library", icon = Icons.Default.Menu, subtitle = null) {
                                PxSwitch(vm.peekMenu, { vm.togglePeekMenu(); if (vm.peekMenu) { centers[CameraSave.PREVIEW] = sendAt - androidx.compose.ui.geometry.Offset(vm.pageShift, 0f); vm.previewLanding() } })
                            }
                            // How they land, right under the switch it belongs to.
                            if (vm.gbMode && vm.peekMenu && !vm.docked) Text("How they land", style = MaterialTheme.typography.titleSmall)
                            if (vm.gbMode && vm.peekMenu && !vm.docked) FxRow(vm, vm.hitFx, LibraryHit.entries, { it.label }) {
                                vm.pickHitLook(it); centers[CameraSave.PREVIEW] = sendAt - androidx.compose.ui.geometry.Offset(vm.pageShift, 0f); vm.previewLanding()
                            }
                            if (vm.gbMode && vm.sendLookNow != SendLook.OFF) SettingRow("Stay wrapped", icon = Icons.Default.Mail, subtitle = "Until you open the Library") {
                                PxSwitch(vm.stayWrapped, { vm.toggleStayWrapped() })
                            }
                        }
                        if (vm.gbMode) Group(vm, "Combining", Icons.Default.Layers) {
                            Text("Combining colors", style = MaterialTheme.typography.titleSmall)
                            var combineAt by remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
                            // Three shots side by side above the row, as if picked in a grid.
                            fun showCombine() {
                                for (k in 0 until 3) centers[CameraSave.PREVIEW - k] = androidx.compose.ui.geometry.Offset(
                                    combineAt.left + combineAt.width * (k * 2 + 1) / 6f, combineAt.top - combineAt.width / 6f)
                                vm.previewCombine()
                            }
                            if (vm.gbMode) FxRow(vm, vm.combineFx, CombineLook.shownIn(vm.playerLook, vm.ctrLook), { it.label }, Modifier.onGloballyPositioned { combineAt = it.boundsInRoot() }) { vm.pickCombineLook(it); showCombine() }
                            if (vm.gbMode && vm.combineLookNow == CombineLook.POP) SettingRow("Swing", icon = Icons.Default.SwapVert, subtitle = "From top to bottom") { PxSwitch(vm.popSwing, { vm.togglePopSwing(); showCombine() }) }
                        }
                        if (vm.gbMode) Group(vm, "Around the app", Icons.Default.Apps) {
                            // Player moves between pages with its dock only, as on the console; the 3DS has its own bounce
                            // (CamViewModel.turnPage): neither offers a choice that wouldn't do anything.
                            if (!vm.playerLook && !vm.ctrLook) Text("Switching pages", style = MaterialTheme.typography.titleSmall)
                            if (!vm.playerLook && !vm.ctrLook) FxRow(vm, vm.pageFx, PageLook.shown, { it.label }) { vm.pickPageLook(it); if (vm.pageLook == PageLook.OFF) vm.sfx(Sfx.CLICK) }
                            Text("Taking a picture", style = MaterialTheme.typography.titleSmall)
                            var shotAt by remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
                            ChipRow(Modifier.onGloballyPositioned { shotAt = it.boundsInRoot().let { r -> androidx.compose.ui.geometry.Rect(r.center, r.width / 6f) } }) {
                                PxChip(vm.shotLook, { vm.pickShotLook(true); vm.previewShot(shotAt) }, { Text("Fly away") })
                                PxChip(!vm.shotLook, { vm.sfx(Sfx.CLICK); vm.pickShotLook(false) }, { Text("Off") })
                            }
                            var growAt by remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                            Text("Opening a photo", style = MaterialTheme.typography.titleSmall)
                            ChipRow(Modifier.onGloballyPositioned { growAt = it.boundsInRoot().center }) {
                                PxChip(vm.growPhotos, { vm.sfx(Sfx.OPEN); vm.pickGrowPhotos(true); vm.previewGrow(growAt) }, { Text("Grow") })
                                PxChip(!vm.growPhotos, { vm.sfx(Sfx.CLICK); vm.pickGrowPhotos(false) }, { Text("Off") })
                            }
                            if (vm.gbMode) Text("Saving", style = MaterialTheme.typography.titleSmall)
                            if (vm.gbMode) FxRow(vm, vm.saveFx, SaveStyle.shownIn(vm.playerLook), { it.labelIn(vm.playerLook) }) { vm.pickSaveStyle(it); if (vm.saveLook) vm.previewSave() }
                            Text("Printing", style = MaterialTheme.typography.titleSmall)
                            ChipRow {
                                PxChip(vm.printLook, { vm.pickPrintLook(true); vm.previewPrint() }, { Text("Paper") })
                                PxChip(!vm.printLook, { vm.sfx(Sfx.CLICK); vm.pickPrintLook(false) }, { Text("Off") })
                            }
                        }
                        if (vm.gbMode) Group(vm, "Small touches", Icons.Default.AutoAwesome) {
                            Text("Sharing, film rolls, windows, switches, palettes", style = MaterialTheme.typography.titleSmall)
                            ChipRow {
                                PxChip(vm.extraFx, { vm.pickExtraFx(true) }, { Text("On") })
                                PxChip(!vm.extraFx, { vm.sfx(Sfx.CLICK); vm.pickExtraFx(false) }, { Text("Off") })
                            }
                        }
                        if (!vm.gbMode && vm.retroShown) Text("More effects in Retro mode.", style = MaterialTheme.typography.bodySmall)
                    }
                    SettingsPage.SONGS -> FoundSettings(vm, songs = true)
                    SettingsPage.STEREO -> FoundSettings(vm, songs = false)
                    SettingsPage.PHOTOS -> {
                        Group(vm, "Library", Icons.Default.Collections) {
                            SettingRow("Bin", icon = Icons.Default.Delete, subtitle = null) {}
                            ChipRow {
                                Library.BIN_HOURS.forEach { h -> PxChip(vm.binHours == h, { vm.pickBinHours(h) }, label = { Text(binLabel(h)) }) }
                            }
                            if (vm.binHours == 0) Text("Removed photos are gone at once, no Undo.", color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall)
                            SettingRow("Find color sets", icon = Icons.Default.Palette, subtitle = "Filter shots that go together") {
                                PxSwitch(vm.findSets, { vm.toggleFindSets() })
                            }
                            if (vm.paintFound) SettingRow("Show Mario Paint", icon = Icons.Default.Brush, subtitle = "Tab in the library") { PxSwitch(vm.paintOn, { vm.sfx(Sfx.CLICK); vm.turnPaint(!vm.paintOn) }) }
                        }
                        // The phone's own camera and pictures: an extra, not part of the cartridge.
                        Group(vm, "Phone", Icons.Default.PhotoCamera) {
                            SettingRow("Phone camera", icon = Icons.Default.PhotoCamera, subtitle = "On the Camera page") { PxSwitch(vm.phoneCamera, { vm.togglePhoneCamera() }) }
                        }
                    }
                    SettingsPage.ABOUT -> {
                        if (!BuildConfig.SELF_UPDATE) Group(vm, "Version", Icons.Default.Info) { Text(updater.installed) }
                        else Group(vm, "Updates", Icons.Default.SystemUpdate) {
                            SettingRow("Look for updates", icon = Icons.Default.SystemUpdate, subtitle = "When Handheld Studio opens") { PxSwitch(auto, { updater.setAutomatic(it) }) }
                            SettingRow("Version", icon = Icons.Default.Info, subtitle = updater.installed) {
                                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = !update.checking, onClick = { updater.check() }) {
                                    Text(if (update.checking) "Checking…" else "Check")
                                }
                            }
                            // What Check found, right here (the same card as on the Cartridge page).
                            update.newer?.let { r -> UpdateCard(vm, r, update.progress, onUpdate = updater::install) }
                        }
                        val openAll = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { it?.let(vm::openSaveFile) }
                        Group(vm, "Backup of Handheld Studio", Icons.Default.SaveAlt) {
                            Text("Photos, borders, songs, 3D and settings in one file.", style = MaterialTheme.typography.bodySmall)
                            ChipRow {
                                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { vm.backUpAll() }) { Text("Back up") }
                                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { openAll.launch(arrayOf("*/*")) }) { Text("Restore…") }
                            }
                        }
                        var report by remember { mutableStateOf<Boolean?>(null) }
                        Group(vm, "Problems and ideas", Icons.Default.BugReport) {
                            ChipRow {
                                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); report = true }) { Text("Report a problem…") }
                                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); report = false }) { Text("Suggest something…") }
                            }
                        }
                        report?.let { ReportDialog(vm, it) { vm.sfx(Sfx.CLOSE); report = null } }
                        Text("Credits", style = MaterialTheme.typography.titleSmall)
                        Text("Based on FlashGBX by Lesserkuma, with work by many others.", style = MaterialTheme.typography.bodySmall)
                        Text("Not affiliated with Nintendo, insideGadgets or Lesserkuma.", style = MaterialTheme.typography.bodySmall)
                        val links = androidx.compose.ui.platform.LocalUriHandler.current
                        var credits by remember { mutableStateOf(false) }
                        ChipRow {
                            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); credits = true }) { Text("Everyone and licenses") }
                            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { links.openUri(Updater.WEBSITE) }) { Text("Source code") }
                            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { links.openUri(Updater.PRIVACY) }) { Text("Privacy") }
                        }
                        if (credits) CreditsDialog(vm) { vm.sfx(Sfx.CLOSE); credits = false }
                    }
                    SettingsPage.CARTRIDGE -> {
                        Group(vm, "Reading", Icons.Default.Download) {
                            SettingRow("Read when plugged in", icon = Icons.Default.Usb, subtitle = null) { PxSwitch(vm.autoRead, { vm.toggleAutoRead() }) }
                            if (vm.autoRead) SettingRow("Move all when plugged in", icon = Icons.Default.MoveToInbox,
                                subtitle = "Then frees the cartridge") {
                                PxSwitch(vm.autoDump, { askNotify { vm.toggleAutoDump() } })
                            }
                            if (vm.autoRead && vm.songsUnlocked) SettingRow("Keep LSDj songs when plugged in", icon = Icons.Default.LibraryMusic, subtitle = null) {
                                PxSwitch(vm.keepSongsIn, { vm.toggleKeepSongsIn() })
                            }
                            SettingRow("Photos the camera wrote over", icon = Icons.Default.Restore, subtitle = "How long they stay shown") {}
                            ChipRow {
                                listOf(0 to "Off", 1 to "Until next read", 3 to "For 3 reads", -1 to "Until closed").forEach { (n, l) ->
                                    PxChip(vm.lostReads == n, { vm.pickLostReads(n) }, label = { Text(l) })
                                }
                            }
                        }
                        Group(vm, "Reader", Icons.Default.Usb) {
                            SettingRow("Fast reading", icon = Icons.Default.Speed, subtitle = "Turn off if reads act up") {
                                PxSwitch(vm.fastReads, { vm.toggleFastReads() })
                            }
                        }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { vm.readRolls() }) {
                            GbIcon(Icons.Default.PhotoLibrary); Text("Photo! rolls to the library")
                        }
                    }
                }
            }
        }
    } }
    // 3DS: back is a grey tab in the bottom-left corner instead of the arrow, over the page, which goes on behind it.
    if (LocalCtrLook.current) androidx.compose.foundation.layout.Box(Modifier.align(Alignment.BottomStart)) { CtrControls.BackTab(page != null, vm::sfx) { vm.openSettings(null) } }
    }
}

/** Settings → Songs or 3D: a switch that only hides it, its settings, and a way to delete what it keeps on the phone. */
@Composable
private fun FoundSettings(vm: CamViewModel, songs: Boolean) {
    var wipe by remember { mutableStateOf<String?>(null) }
    var counts by remember { mutableStateOf(0 to 0) }; var kept by remember { mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(vm.stereoFiles, wipe) { counts = vm.stereoCounts(); kept = vm.keptCount() }
    val err = MaterialTheme.colorScheme.error
    @Composable fun wipeButton(what: String) = AppOutlinedButton(shape = btnShape(), border = BorderStroke(2.dp, err), colors = ButtonDefaults.outlinedButtonColors(contentColor = err),
        onClick = { vm.sfx(Sfx.WARNING); wipe = what }) { GbIcon(Icons.Default.Delete); Text(if (what == "songs") "Delete Songs' data…" else "Delete 3D photos' data…") }
    if (songs) Group(vm, "Songs", Icons.Default.MusicNote) {
        SettingRow("Show Songs", icon = Icons.Default.MusicNote, subtitle = null) { PxSwitch(vm.songsOn, { vm.turnSongs(!vm.songsOn) }) }
        val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.useLsdjRom(u) }
        SettingRow("LSDj game file", icon = Icons.Default.VideogameAsset, subtitle = vm.lsdjRomName ?: "To play songs") {
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); pick.launch(arrayOf("*/*")) }) { Text(if (vm.lsdjRomName == null) "Add…" else "Change…") }
        }
        SettingRow("LSDj copies tool", icon = Icons.Default.SdCard, subtitle = "On Songs: copy, rename, delete") { PxSwitch(vm.lsdjTool, { vm.turnLsdjTool(!vm.lsdjTool) }) }
        // Its licence doesn't allow passing it on: only the way to its maker.
        val links = androidx.compose.ui.platform.LocalUriHandler.current
        SettingRow("Get LSDj", icon = Icons.Default.Download, subtitle = "On its maker's site") {
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); links.openUri(LsdjHelp.SITE) }) { Text("Open") }
        }
        val paint = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.usePaintGame(u) }
        SettingRow("Mario Paint game file", icon = Icons.Default.VideogameAsset, subtitle = "For the game's own sounds".takeIf { vm.paintSound == null }) {
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); paint.launch(arrayOf("*/*")) }) { Text(if (vm.paintSound == null) "Add…" else "Change…") }
        }
        if (vm.paintSound != null) { SettingRow("Instruments", icon = Icons.Default.MusicNote, subtitle = "For Mario Paint songs") {}
            ChipRow { listOf(false to MarioPaint.NAME, true to "Handheld Studio").forEach { (own, l) -> PxChip(vm.ownBand == own, { vm.pickBand(own) }, { Text(l) }) } } }
        wipeButton("songs")
    }
    if (!songs) Group(vm, "3D", Icons.Default.ViewInAr) {
        SettingRow("Show 3D", icon = Icons.Default.ViewInAr, subtitle = "3D camera and 3D photos") { PxSwitch(vm.stereoOn, { vm.turnStereo(!vm.stereoOn) }) }
        if (vm.stereoOn) SettingRow("Wiggle 3D tiles", icon = Icons.Default.ViewInAr, subtitle = "Both eyes in turn") { PxSwitch(vm.stereoWiggle, { vm.turnStereoWiggle(!vm.stereoWiggle) }) }
        if (vm.stereoOn) SettingRow("Play 3D video tiles", icon = Icons.Default.Videocam, subtitle = "A few moments of each") { PxSwitch(vm.stereoPlay, { vm.turnStereoPlay(!vm.stereoPlay) }) }
        if (vm.stereoOn) SettingRow("Read from the 3DS card", icon = Icons.Default.SdCard, subtitle = "Newest first") {}
        if (vm.stereoOn) ChipRow { listOf(100 to "100", 500 to "500", 0 to "All").forEach { (n, l) -> PxChip(vm.cardLimit == n, { vm.pickCardLimit(n) }, { Text(l) }) } }
        if (counts != 0 to 0 || vm.stereoTree != null) wipeButton("3d")
    }
    fun n(k: Int, one: String, many: String = one + "s") = if (k == 1) "1 $one" else "$k $many"
    wipe?.let { w ->
        var taken by remember { mutableStateOf(false) }
        AppDialog(onDismissRequest = { wipe = null },
            title = { Text(if (w == "songs") "Delete Songs' data?" else "Delete 3D photos' data?") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (w == "songs") { Text(listOfNotNull(kept.takeIf { it > 0 }?.let { n(it, "song") + " kept in Handheld Studio" }, "LSDj's game file".takeIf { vm.lsdjRomName != null || vm.paintSound == null }, "Mario Paint's sounds".takeIf { vm.paintSound != null }).joinToString("\n") { tr(it) })
                    Text("This can't be undone.")
                    Text("Your cartridge and Download/Handheld Studio stay.", style = MaterialTheme.typography.bodySmall) }
                else { Text(if (counts.second > 0) n(counts.second, "opened photo") + " kept in Handheld Studio" else "The link to the 3DS card")
                    Text("This can't be undone.")
                    if (counts.first > 0) CheckRow(taken, { taken = it }, "Also " + (if (counts.first == 1) "the 3D photo I took" else "the ${counts.first} 3D photos I took"))
                    Text("The SD card stays as it is.", style = MaterialTheme.typography.bodySmall) }
            } },
            confirmButton = { AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = err, contentColor = MaterialTheme.colorScheme.onError),
                onClick = { wipe = null; if (w == "songs") vm.wipeSongs() else vm.wipeStereo(taken) }) { Text("Delete") } },
            dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); wipe = null }) { Text("Cancel") } })
    }
}

/** A box of related settings with a short header, so a page reads as a few groups instead of one long list. */
@Composable
private fun Group(vm: CamViewModel, title: String, icon: ImageVector? = null, inside: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    // Settings that come and go with another one: the box grows and shrinks round them.
    val content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = { Column(Modifier.fillMaxWidth().opensUp(vm), verticalArrangement = Arrangement.spacedBy(12.dp), content = inside) }
    if (LocalCtrLook.current) { CtrControls.Group(title, Modifier.fillMaxWidth(), icon, content); return }
    val gb = LocalGbLook.current
    val shape = pxShape(16.dp)
    Column(
        Modifier.fillMaxWidth()
            .then(if (gb) Modifier.consoleFrame(Modifier.border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline), shape))
                else if (LocalPlayerLook.current) with(PlayerLook) { Modifier.panel() }
                else Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow, shape))
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // GB mode: the header is a dark bar across the box, like a Game Boy menu title, so it can't pass for a setting.
        // Super: a white label box with a black outline, like the era's paint program.
        if (gb && LocalSuper.current?.kind == IntroStyle.SGB) androidx.compose.foundation.layout.Box(Modifier.background(Color.White).border(2.dp, Color(0xFF101010)).padding(horizontal = 8.dp, vertical = 3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Color(0xFF101010))
        } else if (gb) androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary).padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimary)
        } else if (LocalPlayerLook.current) Text(title, style = MaterialTheme.typography.titleMedium, color = PlayerLook.sky,
            modifier = with(PlayerLook) { Modifier.fillMaxWidth().heading().padding(bottom = 4.dp) })
        else Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
}

/** Points out [key]'s row after an unlock ([CamViewModel.spotlight]): scrolled to, with a blinking box round it. */
@Composable
private fun Spot(vm: CamViewModel, key: String, content: @Composable () -> Unit) {
    val on = vm.spotlight == key
    val bring = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var lit by remember { mutableStateOf(false) }
    LaunchedEffect(on) {
        if (!on) { lit = false; return@LaunchedEffect }
        runCatching { bring.bringIntoView() }
        // Blinks like a cursor: on and off, no fading.
        while (true) { lit = !lit; kotlinx.coroutines.delay(320) }
    }
    val edge = pxBorder() ?: androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
    androidx.compose.foundation.layout.Box(Modifier.bringIntoViewRequester(bring)
        .then(if (lit) Modifier.border(androidx.compose.foundation.BorderStroke(edge.width, MaterialTheme.colorScheme.primary), MaterialTheme.shapes.small) else Modifier)
        .padding(4.dp)) { content() }
}

@Composable
internal fun SettingRow(title: String, icon: ImageVector?, subtitle: String?, control: @Composable () -> Unit) {
    val row = remember(title) { SwitchRow(title) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        // A small picture of what each setting does, so the rows don't all look alike.
        RowIcon(icon)
        // Tapping the words flips the switch too.
        Column(Modifier.weight(1f).padding(end = 8.dp).pointerInput(row) { detectTapGestures { row.flip?.invoke() } }) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalSwitchRow provides row, content = control)
    }
}

/** The icon column every settings row shares, so titles line up. */
@Composable
private fun RowIcon(icon: ImageVector?) {
    if (icon != null) androidx.compose.foundation.layout.Box(Modifier.padding(end = 12.dp).width(22.dp), contentAlignment = Alignment.Center) {
        LocalRowTint.current?.let { SmallIcon(icon, it) } ?: SmallIcon(icon) }
}


/** The reader being plugged in, its cartridge going in, and out again: what [CamViewModel.plugLook] does to the card on the Cartridge page. */
@Composable
private fun PlugPreview(vm: CamViewModel) {
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { for (ms in listOf(250L, 700L, 1200L, 350L)) { kotlinx.coroutines.delay(ms); step++ } }
    androidx.compose.foundation.layout.Box {
        ReaderCard(vm, {}, {}, present = step in 1..3, cartIn = step == 2)
        // Only to look at.
        androidx.compose.foundation.layout.Box(Modifier.matchParentSize().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { })
    }
}

/**
 * An effect's choices, each once, by what it plays. The look's own has a star: picked while nothing else is, and
 * tapping it goes back to following the look.
 */
@Composable
private fun <T : Enum<T>> FxRow(vm: CamViewModel, fx: FxPick<T>, choices: List<T>, label: (T) -> String, modifier: Modifier = Modifier, pick: (T?) -> Unit) {
    val at = fx.pick; val own = fx.lookOwn
    androidx.compose.runtime.key(vm.fxCleared) { ChipRow(modifier) {
        choices.forEach { l -> val on = if (at == null) l == own else at == l
            PxChip(on, { pick(if (l == own) null else l) }, { Text(label(l)) }, icon = if (l == own) Icons.Default.Star else null,
                modifier = Modifier.chosen(on).semantics { if (l == own) stateDescription = tr("The look's own") }) }
    } }
}
