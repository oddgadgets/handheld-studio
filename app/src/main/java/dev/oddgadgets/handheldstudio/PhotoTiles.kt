package dev.oddgadgets.handheldstudio

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// The photo tiles of the Cartridge page and the Library, and how each one loads in and goes.
/** The order a recovered photo's patches come up in ([ReviveLook.DEVELOP]). */
private val PATCHES = (0 until 224).shuffled(kotlin.random.Random(5))

/** Where a tile is, or that it's gone (unspecified). */
internal fun MutableMap<Int, Offset>.place(index: Int, at: Offset) { if (at.isSpecified) put(index, at) else remove(index) }

/** Player, Shredder: when piece [k] of the block shakes loose, bottom rows first (0..1 of the effect). */
private fun crumbleAt(k: Int): Float { val x = k % FlyIn.COLS; val y = k / FlyIn.COLS; return 0.02f + 0.5f * (FlyIn.ROWS - 1 - y) / (FlyIn.ROWS - 1f) + 0.08f * ((x * 37 + y * 11) % 7) / 7f }
/** Player, Develop: when piece [k] has settled in its place. */
private fun settleAt(k: Int) = 0.3f + 0.62f * ((k * 29 + 7) % FlyIn.N) / FlyIn.N

@Composable
private fun Thumb(p: CameraSave.Photo, palette: Palette, exploding: Boolean = false, out: DeleteLook = DeleteLook.STAMP, back: ReviveLook = ReviveLook.GLOW, stayInPlace: Boolean = false,
                  /** [exploding] is a delete that can be undone; [own]: how photos are deleted here, which says how a marked one lies ([ownMark]). */
                  soft: Boolean = false, own: DeleteLook = DeleteLook.STAMP,
                  /** Marked as deleted, its tiles are partly wrong ([Glitch]). */
                  garbled: Boolean = false,
                  /** Not sent away or wiped: something to see here. */
                  there: Boolean = true,
                  /** Also on the other side: kept in the library (a cartridge photo), or on the cartridge (a library photo). */
                  elsewhere: Boolean = false,
                  /** One of the favorites: a star in the corner. */
                  starred: Boolean = false,
                  shove: () -> Offset = { Offset.Zero }, onPlaced: (Offset) -> Unit = {}, explodeDelay: Long = 0, reviving: Boolean = false, picked: Boolean = false, onLongClick: (() -> Unit)? = null,
                  /** Player: in its glass block ([PlayerLook.cube]), which moves, breaks and comes [near] as a whole. */
                  cubed: Boolean = false, near: PlayerLook.Near? = null,
                  /** 3DS: in its print frame ([CtrControls.print]), which hops, jolts and drops with the picture. */
                  framed: Boolean = false,
                  /** A 3D photo's own picture (both eyes when its tile wiggles), instead of drawing [p]'s pixels. */
                  pictures: List<androidx.compose.ui.graphics.ImageBitmap>? = null, onClick: () -> Unit) {
    val stamp = out == DeleteLook.STAMP; val glowing = FxColors.of(FxLook.look, palette, FxLook.night, FxThing.POST)[if (FxLook.night) 0 else 2]
    // An animation plays its frames; a 3D photo's eyes take turns.
    val reel = remember(p.pixels, p.color, p.parts, palette, pictures) {
        if (pictures != null) Reel(pictures.size) { pictures[it] } else { val all = p.stills; Reel(all.size, room = 0) { Thumbs.of(all[it], palette) } } }  // Thumbs keeps them
    val bmp = reel.playing((if (p.stereo != null) Wiggle.ms else p.frameMs).coerceAtLeast(60).toLong())
    // Only worked out once it's needed.
    val broke by remember(bmp) { lazy { Glitch.Pic(bmp) } }
    val gb = LocalGbLook.current; val printed = LocalCtrLook.current
    // The print frame's edge (CtrControls.print's padding): the tile's own size is the picture inside it.
    val frameInset = if (framed) with(androidx.compose.ui.platform.LocalDensity.current) { 4.dp.roundToPx() } else 0
    val light = Color(0xFF000000 or palette.colors[0].toLong()); val dark = Color(0xFF000000 or palette.colors[3].toLong())
    // Explosion: a quick shake, then the picture flashes, shrinks away and bursts into palette-coloured pixels.
    val boom = remember(p.index) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(exploding, reviving) { if ((exploding || reviving) && (out == DeleteLook.CORRUPT || out == DeleteLook.GLITCH)) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { broke.mem } }
    // Deleted with deleted photos shown: it goes into its look's own marked state and stays ([MarkFx]); recovered, it comes back out of it.
    val marking = exploding && soft && stayInPlace && out.ownMark
    val unmarking = reviving && back == ReviveLook.REWIND && stayInPlace && own.ownMark
    LaunchedEffect(exploding) {
        if (exploding) { kotlinx.coroutines.delay(explodeDelay); boom.animateTo(1f, androidx.compose.animation.core.tween((if (marking) out.markMs else out.ms).toInt() - 50, easing = androidx.compose.animation.core.LinearEasing)) }
        else boom.snapTo(0f)
    }
    // Recovery: a beam of light, the picture fading in from white, and sparkles drifting up.
    val glow = remember(p.index) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(reviving) {
        if (reviving) { glow.snapTo(0f); glow.animateTo(1f, androidx.compose.animation.core.tween((if (unmarking) own.markMs else if (back == ReviveLook.REWIND) out.backMs else back.ms).toInt().coerceAtLeast(1), easing = androidx.compose.animation.core.LinearEasing)) }
        else glow.snapTo(0f)
    }
    // Rewinding: the way it was deleted ([out]), backwards.
    val rewinds = reviving && back == ReviveLook.REWIND
    val g = if (rewinds) 0f else glow.value
    val t = if (marking || unmarking) 0f else if (rewinds) out.back(glow.value) else boom.value
    val left by remember(boom, out, stayInPlace, rewinds, marking, unmarking) { androidx.compose.runtime.derivedStateOf { !marking && !unmarking && out.leaves(if (rewinds) out.back(glow.value) else boom.value, stayInPlace) } }
    // How far into its marked state, and which: 1 while it lies there marked, also under Delete forever, which starts from there.
    val markLook = if (marking) out else own
    val mk = when { marking -> boom.value; unmarking -> 1f - glow.value; p.deleted && stayInPlace && own.ownMark -> 1f; else -> 0f }
    val blocks = remember(bmp) { lazy { mosaic(bmp, MOSAIC) } }
    // Crumbled in the Player: the loose cubes float, on a slow clock of their own.
    val floating = if (cubed && mk > 0f && markLook == DeleteLook.SHRED) androidx.compose.animation.core.rememberInfiniteTransition("loose").animateFloat(0f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(7000, easing = androidx.compose.animation.core.LinearEasing)), "float") else null
    val shards = remember(p.index) {
        val r = java.util.Random(p.index * 7919L)
        List(28) { floatArrayOf(r.nextFloat() * 6.283f, 0.5f + r.nextFloat(), r.nextInt(4).toFloat(), 0.5f + r.nextFloat()) }
    }
    // Told where it is (its real middle, also when it's half scrolled away), and when it's gone.
    val placed = androidx.compose.runtime.rememberUpdatedState(onPlaced)
    var at by remember { mutableStateOf(Offset.Unspecified) }
    // Player: where in this tile the photo shows inside its block, for the pieces it breaks into or is built from.
    val spot = remember { arrayOf(androidx.compose.ui.geometry.Rect.Zero) }
    androidx.compose.runtime.DisposableEffect(p.index) { val tell = placed.value; if (at.isSpecified) tell(at); onDispose { tell(Offset.Unspecified) } }
    Box(Modifier
        .onGloballyPositioned { at = it.localToRoot(Offset(it.size.width / 2f, it.size.height / 2f)); onPlaced(at)
            if (cubed) { val o = it.localToRoot(Offset.Zero); spot[0] = PlayerLook.photoSpot(androidx.compose.ui.geometry.Rect(o, it.size.toSize()), it.findRootCoordinates().size.toSize()).translate(-o) }
            TileSize.px = it.size.width - 2 * frameInset }
        .graphicsLayer {
            shove().let { translationX = it.x; translationY = it.y }
            // Recovering: it lifts off, floats with a gentle bob while it heals, then settles back down.
            if (g > 0f && g < 1f && back == ReviveLook.GLOW) {
                val rise = kotlin.math.sin((g / 0.25f).coerceAtMost(1f) * Math.PI.toFloat() / 2)
                val settle = ((g - 0.8f) / 0.2f).coerceIn(0f, 1f)
                val lift = rise * (1f - settle * settle)
                translationY += -lift * size.height * 0.14f + kotlin.math.sin(g * 14f) * 2.5f * lift
                shadowElevation = 18f * lift
            }
            if (stamp) {
                // Stamped: the X slams in (a little squash on impact); then, unless deleted photos are shown, it drops away.
                // The moment the X lands the photo is slammed flat and kicked, then wobbles back.
                if (t >= 0.35f) {
                    val dt = (t - 0.35f) * EXPLODE_MS / 1000f
                    val hitK = kotlin.math.exp(-dt * 12f) * kotlin.math.cos(dt * 45f)
                    // A jolt down and back, without squashing (squashing would stretch the pixels unevenly).
                    translationY += 6f * density * hitK
                }
                if (!stayInPlace) {
                    val drop = ((t - 0.6f) / 0.4f).coerceIn(0f, 1f)
                    translationY += drop * drop * size.height * 0.5f
                    alpha = 1f - drop
                }
            } else if (out == DeleteLook.FALL && t > 0f) {
                // Works loose with a little hop, then drops off the screen, in whole photo pixels.
                val u = size.width / 128f
                val y = if (t < 0.25f) -6f * kotlin.math.sin(t / 0.25f * Math.PI.toFloat()) else ((t - 0.25f) / 0.75f).let { it * it } * 1200f
                translationY += y.roundToInt() * u
                // Player and 3DS aren't pixels: it tips over the edge and tumbles as it goes.
                if (!gb && t > 0.25f) { val q = (t - 0.25f) / 0.75f; val side = if (p.index % 2 == 0) 1f else -1f
                    rotationZ = side * 50f * q; rotationX = -80f * q; cameraDistance = 14f * density }
            } else if (out == DeleteLook.EXPLODE) {
                translationX += if (t in 0.001f..0.3f) kotlin.math.sin(t * 90f) * 6f * (1f - t / 0.3f) else 0f
            }
            markMove(markLook, mk, !gb || FxLook.turns, size.width / 128f, if (p.index % 2 == 0) 1 else -1, if (exploding && !soft && out == DeleteLook.SHRED) (t / 0.12f).coerceAtMost(1f) else 0f)
        }
        // The whole print goes through the shredder, frame and all.
        .shredded(if (out == DeleteLook.SHRED && framed) t else 0f, dark, light)
        .jammed(if (markLook == DeleteLook.SHRED && framed) mk else 0f, dark, light)
        .then(if (!framed) Modifier else with(CtrControls) {
            // Blown up, the print goes with the picture: its frame fades as the pieces fly.
            Modifier.print(picked, film = p.frames != null, fade = { if (out == DeleteLook.EXPLODE && t > 0.3f) 1f - ((t - 0.3f) / 0.2f).coerceIn(0f, 1f) else 1f }) })
        .then(if (!cubed) Modifier else Modifier
            // What's gone of the block is drawn here as pieces on their way ([PlayerLook.BlockPart] leaves them out of the block).
            .drawWithContent {
                drawContent()
                val spotted = spot[0]; val o = spotted.topLeft; val pw = spotted.width; val ph = spotted.height
                val cols = FlyIn.COLS; val rows = FlyIn.ROWS; val cw = pw / cols; val ch = ph / rows; val tw = bmp.width / cols; val th = bmp.height / rows
                if (mk > 0f && markLook == DeleteLook.SHRED && !(out == DeleteLook.EXPLODE && t >= 0.3f)) drawLooseCubes(bmp, mk, spot[0].translate(Offset.Zero), floating?.value ?: 0f, p.index)
                if (out == DeleteLook.EXPLODE && t >= 0.3f) {
                    // It breaks into 4 × 4 little glass blocks, each carrying its piece of the photo: thrown out, tumbling, falling, fading.
                    val q = (t - 0.3f) / 0.7f
                    for (k in 0 until 16) { val (ang, speed, _, _) = shards[k]
                        val tx = k % 4; val ty = k / 4
                        val out2 = Offset(tx - 1.5f, ty - 1.5f) * (pw * 0.18f) + Offset(kotlin.math.cos(ang), kotlin.math.sin(ang)) * (pw * 0.25f * speed)
                        val pos = o + Offset(tx * pw / 4, ty * ph / 4) + out2 * (1f - (1f - q) * (1f - q)) + Offset(0f, q * q * size.height * 0.6f)
                        val s = 1f - 0.35f * q; val bw = pw / 4 * s; val bh = ph / 4 * s
                        drawGlassBit(bmp, tx * (bmp.width / 4), ty * (bmp.height / 4), bmp.width / 4, bmp.height / 4, pos + Offset(pw / 8 - bw / 2, ph / 8 - bh / 2), bw, bh, 1f - q * q, (if (k % 2 == 0) 1f else -1f) * q * speed * 3.5f)
                    }
                } else if (out == DeleteLook.SHRED && t > 0f) {
                    // Crumbles: the block comes apart into little glass cubes that drop out from the bottom row up, each
                    // shaking loose first, then tumbling away.
                    for (k in 0 until FlyIn.N) { val tx = k % cols; val ty = k / cols
                        if (t <= crumbleAt(k)) continue
                        val q = ((t - crumbleAt(k) - 0.06f) / 0.32f).coerceIn(0f, 1f)
                        val shake = if (q == 0f) (if ((t * 90).toInt() % 2 == 0) 1f else -1f) * cw * 0.06f else 0f
                        val side = ((tx * 53 + ty * 29) % 9 - 4) / 4f
                        val pos = o + Offset(tx * cw + shake + side * cw * 0.8f * q, ty * ch + q * q * size.height * 1.3f)
                        drawGlassBit(bmp, tx * tw, ty * th, tw, th, pos, cw, ch, 1f - q * q, side * q * 3f)
                    }
                } else if (g > 0f && g < 1f && back == ReviveLook.DEVELOP) {
                    // Recovered: built out of little glass cubes, each dropping into its place and settling.
                    for (k in 0 until FlyIn.N) { val q = (g - settleAt(k)) / 0.2f + 1f
                        if (q <= 0f || q >= 1f) continue
                        val k2 = 1f + 0.6f * (1f - q) * (1f - q)
                        drawGlassBit(bmp, k % cols * tw, k / cols * th, tw, th, o + Offset(k % cols * cw + cw * (1f - k2) / 2f, k / cols * ch + ch * (1f - k2) / 2f - (1f - q) * (1f - q) * ch * 1.5f), cw * k2, ch * k2, q, (1f - q) * 2f) }
                }
            }
            .then(with(PlayerLook) { Modifier.cube(true, p.index, part = { when {
                out == DeleteLook.EXPLODE && t >= 0.3f -> PlayerLook.BlockPart(alpha = 0f)
                // Its pieces float loose inside the glass ([drawLooseCubes]).
                mk > 0f && markLook == DeleteLook.SHRED -> PlayerLook.BlockPart(photo = false)
                out == DeleteLook.SHRED && t > 0f -> PlayerLook.BlockPart(cells = { t <= crumbleAt(it) })
                // The deleted one goes first.
                g > 0f && g < 1f && back == ReviveLook.DEVELOP -> if (g < 0.1f) PlayerLook.BlockPart(alpha = 1f - g / 0.1f) else PlayerLook.BlockPart(cells = { g >= settleAt(it) }, slot = 1f - g)
                else -> null } }, close = { near?.close?.value ?: 0f }, near = { near?.lit?.value ?: 0f }) }))
        .drawWithContent {
            drawContent()
            if (g > 0f && g < 1f && back == ReviveLook.DEVELOP && printed) {
                // 3DS: an instant photo developing: pale at first, the picture coming up smoothly, warm on the way.
                val e = g * g * (3f - 2f * g)
                drawRect(androidx.compose.ui.graphics.lerp(Color(0xFFF6F2EA), Color(0xFFE8D8B8), e).copy(alpha = 1f - e))
            } else if (g > 0f && g < 1f && back == ReviveLook.DEVELOP && !cubed) {
                // Blank paper first; the picture comes up in patches.
                val u = size.width / 16f; val v = size.height / 14f
                for (k in 0 until 224) { val born = PATCHES[k] / 224f * 0.75f + 0.1f
                    if (g < born) drawRect(light, Offset(k % 16 * u, k / 16 * v), androidx.compose.ui.geometry.Size(u + 0.5f, v + 0.5f))
                    else if (g < born + 0.12f) drawRect(light.copy(alpha = 0.5f), Offset(k % 16 * u, k / 16 * v), androidx.compose.ui.geometry.Size(u + 0.5f, v + 0.5f)) }
            } else if (g > 0f && g < 1f && back == ReviveLook.GLOW) {
                // White wash fading off the picture, a soft beam, and rising sparkles.
                drawRect(Color.White.copy(alpha = (1f - g / 0.6f).coerceIn(0f, 1f) * 0.9f))
                val beam = (if (g < 0.3f) g / 0.3f else (1f - g) / 0.7f).coerceIn(0f, 1f)
                drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFFFFF4C0).copy(alpha = 0.7f * beam), Color.Transparent)),
                    Offset(size.width * 0.2f, 0f), androidx.compose.ui.geometry.Size(size.width * 0.6f, size.height))
                shards.forEach { (ang, speed, _, sz) ->
                    val x = size.width * (0.5f + kotlin.math.cos(ang) * 0.4f)
                    val y = size.height * (1f - ((g * speed + sz * 0.3f) % 1f))
                    val a = kotlin.math.sin(g * 3.1416f) * (0.5f + 0.5f * kotlin.math.sin(g * 20f + ang * 3))
                    // Whole photo pixels on the photo's own grid.
                    val u = size.width / 128f
                    val s = u * kotlin.math.max(1, kotlin.math.round(128f / 28f * sz).toInt())
                    if (printed) { softStar(Offset(x, y), s * 1.8f, Color.White.copy(alpha = a.coerceIn(0f, 1f))); return@forEach }
                    // Player: little glass cubes rising and turning.
                    if (cubed) { drawGlassCube(null, 0, 0, 0, 0, Offset(x, y), s * 1.6f, s * 1.6f, g * 5f + ang, g * 4f - ang, a.coerceIn(0f, 1f), glass = 0.8f); return@forEach }
                    drawRect(Color.White.copy(alpha = a.coerceIn(0f, 1f)), Offset(kotlin.math.floor((x - s / 2) / u) * u, kotlin.math.floor((y - s / 2) / u) * u), androidx.compose.ui.geometry.Size(s, s))
                }
            }
            if (t > 0f && stamp) {
                // A pixel X drops in from above, a whole photo pixel at a time, and slams down; the photo darkens.
                val k = (t / 0.35f).coerceIn(0f, 1f)
                if (t >= 0.35f) drawRect(Color.Black.copy(alpha = ((t - 0.35f) / 0.2f).coerceIn(0f, 1f) * DELETED_DIM))
                if (cubed) amberCross(-(1f - k) * (1f - k) * 12f, k) else if (printed) softCross(k * (2f - k)) else pixelX(light, dark, -((1f - k) * (1f - k) * 96f).toInt())
            } else if (t > 0f && out == DeleteLook.EXPLODE) {
                // Flash over the picture, then shards flying out and fading.
                if (t < 0.45f) drawRect(Color.White.copy(alpha = (if (t < 0.3f) t / 0.3f else (0.45f - t) / 0.15f).coerceIn(0f, 1f) * 0.8f))
                if (t >= 0.3f && !cubed) {
                    val q = (t - 0.3f) / 0.7f
                    val c = Offset(size.width / 2, size.height / 2)
                    val u = size.width / 128f
                    shards.forEach { (ang, speed, slot, sz) ->
                        val d = q * speed * size.width * 0.75f
                        val pos = c + Offset(kotlin.math.cos(ang) * d, kotlin.math.sin(ang) * d + q * q * size.height * 0.3f)
                        // Squares of whole photo pixels, on the photo's grid.
                        val s = u * kotlin.math.max(1, kotlin.math.round(8f * sz * (1f - q * 0.5f)).toInt())
                        if (printed) { fxDot(Color(0xFF000000 or palette.colors[slot.toInt()].toLong()).copy(alpha = 1f - q), pos - Offset(s / 2, s / 2), s); return@forEach }
                        drawRect(Color(0xFF000000 or palette.colors[slot.toInt()].toLong()).copy(alpha = 1f - q),
                            Offset(kotlin.math.floor((pos.x - s / 2) / u) * u, kotlin.math.floor((pos.y - s / 2) / u) * u), androidx.compose.ui.geometry.Size(s, s))
                    }
                }
            }
        }) {
    Box(Modifier
        // Player: the whole block crumbles instead.
        .shredded(if (out == DeleteLook.SHRED && !cubed && !framed) t else 0f, dark, light)
        .jammed(if (markLook == DeleteLook.SHRED && !cubed && !framed) mk else 0f, dark, light)
        .drawWithContent { drawContent(); if (out == DeleteLook.EXPLODE && FxLook.look == IntroStyle.SGB) drawBlast(t, androidx.compose.ui.geometry.Rect(Offset.Zero, size)); if (out == DeleteLook.POOF) drawPoof(t, androidx.compose.ui.geometry.Rect(Offset.Zero, size))
            if (markLook == DeleteLook.POOF) markSmoke(mk, androidx.compose.ui.geometry.Rect(Offset.Zero, size)) }
        .graphicsLayer {
            if (markLook == DeleteLook.POOF) markSquash(mk)
            // Nothing of the picture is left: its frame and number go with it.
            if (t >= 0.96f && (out == DeleteLook.CORRUPT && !stayInPlace || out == DeleteLook.GLITCH || out == DeleteLook.TEAR)) alpha = 0f
            // Turning away into the distance, the way [LoadEffect.ZOOM] comes out of it.
            if (out == DeleteLook.ZOOM && t > 0f) { val (z, a) = zoomIn(1f - t); scaleX = z; scaleY = z; rotationZ = -a; if (t >= 1f) alpha = 0f }
            if (out == DeleteLook.WARP && t > 0f) { val (w, h, up) = warp(t); scaleX = w; scaleY = h; translationY = up * size.height; if (t >= 1f) alpha = 0f }
            if (out == DeleteLook.POOF && t > 0f) {
                // Stretches up a little, is squashed flat, and is gone.
                val k = (t / POOF_AT).coerceIn(0f, 1f); transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                val squash = if (k < 0.35f) -0.5f * kotlin.math.sin(k / 0.35f * Math.PI.toFloat()) else ((k - 0.35f) / 0.65f).let { it * it }
                scaleX = 1f + 0.22f * squash; scaleY = 1f - 0.5f * squash; if (t >= POOF_AT + 0.04f) alpha = 0f
            }
        }
        .graphicsLayer { if (out == DeleteLook.EXPLODE) alpha = if (t < 0.3f) 1f else (1f - (t - 0.3f) / 0.2f).coerceIn(0f, 1f) }
        // Picked photos shrink a little, except in GB mode, where the ring and tick say it (shrinking mixes pixel sizes).
        // 3DS: its print frame says it.
        .graphicsLayer { if (picked && !gb && !printed) { scaleX = 0.86f; scaleY = 0.86f } }
        // Player look: the photo sits in its glass block, no outline of its own.
        // 3DS: square, inside its print frame (CtrControls.print).
        .then(if (LocalPlayerLook.current) Modifier.clip(RoundedCornerShape(2.dp)) else if (LocalCtrLook.current) Modifier.clipToBounds()
            else Modifier.clip(pxShape(6.dp)).border(1.dp, if (out == DeleteLook.GLITCH && t >= 0.8f) Color.Transparent else MaterialTheme.colorScheme.outline, pxShape(6.dp)))
        .drawWithContent { drawContent(); if (out == DeleteLook.WARP && t > 0f) { val (w, _, _, white) = warp(t); drawRect(androidx.compose.ui.graphics.lerp(glowing, Color.White, w.coerceIn(0f, 1f)).copy(alpha = white)) } }
        .combinedClickable(onLongClickLabel = onLongClick?.let { tr("Select") }, onLongClick = onLongClick, onClick = onClick)) {
        Image(
            bmp, tr(p.title),
            modifier = Modifier.fillMaxWidth().aspectRatio(128f / 112f).noGrid(there && !left && !LocalPlayerLook.current)
                .drawWithContent {
                    val wrong = when { t > 0f && out == DeleteLook.CORRUPT -> broke.show(Glitch.beat(t), true) { Glitch.marked(it, p.index, t, stayInPlace) }; t > 0f && out == DeleteLook.GLITCH -> broke.show(Glitch.dying(t, p.index), true) { Glitch.forGood(it, p.index, t, p.deleted && garbled, broke.keep) }
                        p.deleted && garbled -> Thumbs.garbled(bmp, p.index); else -> null }
                    if (wrong != null) drawImage(wrong, IntOffset.Zero, IntSize(wrong.width, wrong.height), IntOffset.Zero, IntSize(size.width.toInt(), size.height.toInt()), filterQuality = if (wrong.width == Glitch.W) FilterQuality.None else FilterQuality.Low)
                    else if (t > 0f && out == DeleteLook.TEAR) drawTorn(bmp, t)
                    else if (mk > 0f && markLook == DeleteLook.TEAR) drawTornMark(bmp, mk, light, DELETED_DIM * mk)
                    else if (mk >= MARK_POOF && markLook == DeleteLook.POOF) drawMosaic(blocks.value)
                    // Its pieces are in the block's glass now.
                    else if (mk > 0f && markLook == DeleteLook.SHRED && cubed) Unit
                    else drawContent()
                    if (mk > 0f && markLook != DeleteLook.TEAR && !(markLook == DeleteLook.SHRED && cubed)) markDim(mk)
                    // Staying where it is: it blinks dark.
                    if (!p.deleted && t >= 0.6f && stayInPlace && out == DeleteLook.CORRUPT && (t < 0.68f || t >= 0.78f)) drawRect(Color.Black.copy(alpha = DELETED_DIM))
                    // Deleted: darkened; in GB mode with a pixel X in the palette's lightest shade, unless what's gone wrong in it says so already.
                    if (p.deleted && mk == 0f && !(out == DeleteLook.GLITCH && t > 0.04f)) {
                        drawRect(Color.Black.copy(alpha = DELETED_DIM))
                        if (gb && garbled) Unit else if (gb) pixelX(light, dark) else if (cubed) amberCross() else if (printed) softCross()
                    }
                },
            // A panorama keeps its shape; a 3D photo fills the tile, as a gallery's do.
            contentScale = if (p.stereo != null) ContentScale.Crop else if (p.width * 112 in p.height * 100..p.height * 156) ContentScale.FillBounds else ContentScale.Fit,
            filterQuality = if (p.stereo != null) FilterQuality.Medium else FilterQuality.Low,
        )
        if (p.deleted && !gb && !cubed && !printed) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color(0x99000000), pxShape(10.dp)).padding(3.dp)) {
            Icon(Icons.Default.Delete, tr("Deleted"), Modifier.size(14.dp), tint = Color.White)
        } else if (elsewhere && !p.deleted) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color(0x99000000)).padding(3.dp)) {
            // A cartridge photo already in the library shows the library's icon; a library photo on the cartridge, the cartridge's.
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White) {
                if (gb) GbIcon(if (p.inLibrary) CartridgeIcon else Icons.Default.PhotoLibrary, gap = false)
                else Icon(if (p.inLibrary) CartridgeIcon else Icons.Default.PhotoLibrary,
                    tr(if (p.inLibrary) "On the cartridge" else "In the library"), Modifier.size(14.dp), tint = Color.White)
            }
        }
        val star = Modifier.starPop(starred, p.index)
        if (starred && !p.deleted) Box(Modifier.align(Alignment.TopStart).padding(4.dp).then(star).background(Color(0x99000000)).padding(3.dp)) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White) {
                if (gb) GbIcon(Icons.Default.Star, gap = false) else Icon(Icons.Default.Star, tr("Favorite"), Modifier.size(14.dp), tint = Color.White) }
        }
        // In the library's bin: the hours it has left, where cartridge photos show their number.
        val lost = p.index in CameraSave.LOST_BASE until CameraSave.LIBRARY_BASE
        if (lost) Text("!", color = Color.White, style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.align(Alignment.Center).background(Color(0x99000000)).padding(horizontal = 12.dp))
        // A cartridge photo marked as deleted has no place in the album: no number (it used to jump to one after the last).
        val label = if (lost || p.index == CameraSave.ERASE_PREVIEW || p.stereo != null && !p.inLibrary) null else if (!p.inLibrary) "%02d".format(p.index + 1).takeIf { !p.deleted } else p.binnedAt?.let { Library.hoursLeft(it) }?.let { "$it h" }
        if (label != null) TileNumber(label, Modifier.align(Alignment.BottomEnd))
    }
    // An animation (play mark), a merge (layers mark) or a 3D photo, in the corner like the colour mark.
    // Bottom left: the bottom right holds the number or the bin's hours.
    if (p.stereo != null && !p.stereo.flat) Box(Modifier.align(Alignment.BottomStart).padding(4.dp).background(Color(0x99000000)).padding(3.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White) {
            // A 3D video: a film mark beside the 3D one.
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (p.stereo.video) { if (LocalGbLook.current) GbIcon(Icons.Default.Videocam, gap = false) else Icon(Icons.Default.Videocam, tr("Video"), Modifier.size(14.dp), tint = Color.White) }
                if (LocalGbLook.current) GbIcon(Icons.Default.ViewInAr, gap = false) else Icon(Icons.Default.ViewInAr, tr("3D"), Modifier.size(14.dp), tint = Color.White)
            }
        }
    }
    if (p.parts != null) Box(Modifier.align(Alignment.BottomStart).padding(4.dp).background(Color(0x99000000)).padding(3.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White) {
            // Which kind: from the name it was kept under (the Merge mode's label).
            val kind = p.label?.substringBefore(" ·").orEmpty()
            val icon = when {
                p.frameMs > 0 -> Icons.Default.PlayArrow
                kind.startsWith("HDR") -> Icons.Default.HdrOn
                kind.startsWith("Panorama") -> Icons.Default.Panorama
                else -> Icons.Default.Layers
            }
            if (LocalGbLook.current) GbIcon(icon, gap = false) else Icon(icon, tr(if (p.frameMs > 0) "Animation" else "Merged"), Modifier.size(14.dp), tint = Color.White)
        }
    }
    // A colour picture: a little red-green-blue mark in the corner (whole grid cells in GB mode).
    if (p.color != null) {
        val cell = LocalScreenGrid.current?.cellPx?.let { with(androidx.compose.ui.platform.LocalDensity.current) { it.toDp() } }
        val dot = cell?.times(2) ?: 6.dp
        Row(Modifier.align(Alignment.BottomStart).padding(4.dp).background(Color.Black).padding(cell ?: 1.dp)) {
            listOf(Color(0xFFE53935), Color(0xFF43A047), Color(0xFF1E88E5)).forEach { Box(Modifier.size(dot).background(it)) }
        }
    }
    if (picked) PickedMark(ring = !cubed && !printed)
    }
}

/**
 * A photo in the Cartridge or Library grid with the delete and recover animations (GB mode: stamp, explosion,
 * shockwave, revive; plain: fades). One for both pages, so deleting looks and feels the same everywhere.
 */
@Composable
internal fun GridThumb(vm: CamViewModel, p: CameraSave.Photo, picked: Boolean, shove: () -> Offset, onPlaced: (Offset) -> Unit,
                      onLongClick: (() -> Unit)?, moves: Modifier = Modifier, onClick: () -> Unit) {
    val boomAt = vm.exploding.sorted().indexOf(p.index)
    // Outside GB mode it's an everyday app: deleting just fades the photo out (or dims it when deleted
    // photos are shown) and recovering fades it back, instead of the stamp, explosion and shockwave.
    val playful = vm.gbMode
    val fadeAlpha = remember(p.index) { androidx.compose.animation.core.Animatable(1f) }
    if (!playful) {
        val gone = boomAt >= 0
        val back = p.index in vm.reviving
        LaunchedEffect(gone, back) {
            when {
                back -> { fadeAlpha.snapTo(0f); fadeAlpha.animateTo(1f, androidx.compose.animation.core.tween(300)) }
                gone -> fadeAlpha.animateTo(if (vm.showDeleted && vm.stamping) 0.45f else 0f, androidx.compose.animation.core.tween(FADE_MS.toInt()))
                else -> fadeAlpha.snapTo(1f)
            }
        }
    }
    // Player: a picked block comes near; tapped, it comes near and back as the photo opens.
    val near = PlayerLook.rememberNear(p.index, picked); val nowPicked by androidx.compose.runtime.rememberUpdatedState(picked)
    // On its way: the photo itself is the one flying off, so its spot is empty meanwhile.
    // Waiting to arrive (just sent to the library): it shows once its envelope opens on the Library page.
    val sent by remember(p.index) { androidx.compose.runtime.derivedStateOf { vm.sending?.gone(p.index) == true } }
    val arriving by remember(p.index) { androidx.compose.runtime.derivedStateOf { p.index in vm.arrivingIdx } }
    val away = sent || arriving
    val wiped by remember(p.index) { androidx.compose.runtime.derivedStateOf { (vm.wiping?.rubbed?.get(p.index) ?: 0f) > 0f } }
    Box(moves.zIndex(if (playful && boomAt >= 0) 1f else near.above).graphicsLayer { alpha = if (away) 0f else if (!playful) fadeAlpha.value else 1f }
        .turnsUp(vm, p).rubbedOut(vm, p.index)) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val tap: () -> Unit = if (!vm.playerLook) onClick else ({ onClick()
        // Tapped while selecting, it's picked or let go instead ([PlayerLook.Near.show]).
        if (!picked) scope.launch { androidx.compose.runtime.withFrameNanos { }; if (!nowPicked) near.open() }; Unit })
    // Picked, or a copy went off: it hops up a few cells.
    val hop = rememberHop(p.index, picked, sent)
    val cellPx = (LocalScreenGrid.current?.cellPx ?: 1).toFloat()
    val hash = remember(p.pixels) { p.pixels.contentHashCode() }
    // A 3D photo: its file's picture; on the SD card, marked when it's in 3D photos already.
    val pics = p.stereo?.let { rememberStereoThumb(vm, it) ?: NO_PICTURE }
    val elsewhere = if (p.stereo != null) !p.inLibrary && vm.stereoKept(p) else hash in if (p.inLibrary) vm.cartHashes else vm.libraryHashes
    // 3DS: each photo a print in a white frame; picked = the frame turns blue; animations on a strip of film.
    if (vm.ctrLook) Box(with(CtrControls) { Modifier.buildBounce() }) { CtrThumb(vm, p, boomAt, playful, elsewhere, shove, hop, cellPx, onPlaced, picked, onLongClick, tap, near, pics) }
    else Thumb(p, vm.palette, exploding = playful && boomAt >= 0, out = if (p.index in vm.reviving) vm.deleteLook else vm.outLook, back = vm.reviveLook, stayInPlace = vm.showDeleted, soft = vm.stamping, own = vm.deleteLook, there = !away && !wiped, garbled = vm.garbles, elsewhere = elsewhere, starred = vm.isFavorite(p), shove = { (if (playful) shove() else Offset.Zero) - Offset(0f, hop().times(3f).roundToInt() * cellPx) },
        onPlaced = onPlaced, explodeDelay = 60L * boomAt.coerceIn(0, 10), reviving = playful && p.index in vm.reviving,
        picked = picked, onLongClick = onLongClick, onClick = tap, cubed = vm.playerLook, near = near, pictures = pics)
    }
}

@Composable
private fun CtrThumb(vm: CamViewModel, p: CameraSave.Photo, boomAt: Int, playful: Boolean, elsewhere: Boolean, shove: () -> Offset,
                     hop: () -> Float, cellPx: Float, onPlaced: (Offset) -> Unit, picked: Boolean,
                     onLongClick: (() -> Unit)?, tap: () -> Unit, near: PlayerLook.Near, pics: List<androidx.compose.ui.graphics.ImageBitmap>?) =
    Thumb(p, vm.palette, exploding = playful && boomAt >= 0, out = if (p.index in vm.reviving) vm.deleteLook else vm.outLook, back = vm.reviveLook, stayInPlace = vm.showDeleted, soft = vm.stamping, own = vm.deleteLook, elsewhere = elsewhere, starred = vm.isFavorite(p), shove = { (if (playful) shove() else Offset.Zero) - Offset(0f, hop().times(3f).roundToInt() * cellPx) },
        onPlaced = onPlaced, explodeDelay = 60L * boomAt.coerceIn(0, 10), reviving = playful && p.index in vm.reviving,
        picked = picked, onLongClick = onLongClick, onClick = tap, cubed = false, near = near, framed = true, pictures = pics)

/** Thin lines in the screen's own colour between the pixels, like the Game Boy screen look's dot grid. */
@Composable
internal fun DotGaps(paper: Color, share: Float) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val cw = size.width / 128f; val ch = size.height / 112f
        val gw = cw * share; val gh = ch * share
        for (x in 0..128) drawRect(paper, Offset(x * cw - gw / 2, 0f), androidx.compose.ui.geometry.Size(gw, size.height))
        for (y in 0..112) drawRect(paper, Offset(0f, y * ch - gh / 2), androidx.compose.ui.geometry.Size(size.width, gh))
    }
}

private const val ZOOM_TURN = 540f
/** Zoom: how big the photo is at [v] (0..1 of the effect) and how far it's still turned, in degrees. Upright before it fills its place, then a little too big and back. */
internal fun zoomIn(v: Float): Pair<Float, Float> {
    val f = (v / 0.78f).coerceIn(0f, 1f)
    val over = ((v - 0.78f) / 0.22f).coerceIn(0f, 1f)
    return (0.04f + 0.96f * f * f + 0.1f * kotlin.math.sin(Math.PI.toFloat() * over)) to ZOOM_TURN * (1f - f) * (1f - f)
}

/** One shockwave going out from a hit photo. */
internal class Wave(val center: Offset, val start: Long, val strength: Float)
internal const val WAVE_LIFE_NS = 1_100_000_000L
/** Where the whole background is [ms] after a hit, in screen pixels: down, up, less each time, held three frames each. */
internal fun jolt(ms: Float, strength: Float): Int {
    val k = (ms / 50f).toInt(); if (ms < 0f || k >= 6) return 0
    val far = (if (strength > 20f) 3 else 2) - k / 2
    return if (far <= 0) 0 else if (k % 2 == 0) far else -far
}
/** How fast a shockwave crosses the grid, in dp per second. */
internal const val WAVE_SPEED_DP = 2200f

/**
 * One album slot while the camera is being read: an empty frame until the photo has come off the cart, then the
 * chosen entrance. Pixels lays the tiles down in the order the data arrived, Rows drop drops the tile rows onto a
 * stack from the bottom up, Shuffle slides scattered tiles home, Pop springs the whole photo in.
 */
/** [b] washed toward white by [white] (0..1), or with its colours turned over: the load-in's Fade and Pop for a picture that isn't four shades. */
private fun tinted(b: android.graphics.Bitmap, white: Float = 0f, invert: Boolean = false): ImageBitmap {
    val out = android.graphics.Bitmap.createBitmap(b.width, b.height, android.graphics.Bitmap.Config.ARGB_8888)
    val m = if (invert) floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)
        else { val k = 1f - white; floatArrayOf(k, 0f, 0f, 0f, 255f * white, 0f, k, 0f, 0f, 255f * white, 0f, 0f, k, 0f, 255f * white, 0f, 0f, 0f, 1f, 0f) }
    android.graphics.Canvas(out).drawBitmap(b, 0f, 0f, android.graphics.Paint().apply { colorFilter = android.graphics.ColorMatrixColorFilter(m) })
    return out.asImageBitmap()
}

/**
 * Pieces of one picture, all drawn in one go: a load-in has hundreds of tiles per photo, and one by one those were
 * thousands of draws a frame (Shuffle and Dissolve stuttered). [add] a piece of the picture and where it goes (pixels,
 * later ones on top), then [flush].
 */
internal class TileSheet(img: ImageBitmap, smooth: Boolean = true) {
    private val paint = android.graphics.Paint().apply { isFilterBitmap = smooth; shader = android.graphics.BitmapShader(img.asAndroidBitmap(), android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP) }
    private var to = FloatArray(8 * 224); private var from = FloatArray(8 * 224); private var corners = ShortArray(6 * 224); private var n = 0
    fun add(sx: Int, sy: Int, sw: Int, sh: Int, l: Int, t: Int, r: Int, b: Int) {
        if (n * 8 == to.size) { to = to.copyOf(to.size * 2); from = from.copyOf(from.size * 2); corners = corners.copyOf(corners.size * 2) }
        fun put(a: FloatArray, x0: Int, y0: Int, x1: Int, y1: Int) { val i = n * 8
            a[i] = x0.toFloat(); a[i + 1] = y0.toFloat(); a[i + 2] = x1.toFloat(); a[i + 3] = y0.toFloat(); a[i + 4] = x1.toFloat(); a[i + 5] = y1.toFloat(); a[i + 6] = x0.toFloat(); a[i + 7] = y1.toFloat() }
        put(to, l, t, r, b); put(from, sx, sy, sx + sw, sy + sh)
        val c = n * 4; val i = n * 6; intArrayOf(c, c + 1, c + 2, c, c + 2, c + 3).forEachIndexed { k, v -> corners[i + k] = v.toShort() }
        n++
    }
    fun androidx.compose.ui.graphics.drawscope.DrawScope.flush() {
        if (n > 0) drawContext.canvas.nativeCanvas.drawVertices(android.graphics.Canvas.VertexMode.TRIANGLES, n * 8, to, 0, from, 0, null, 0, corners, 0, n * 6, paint)
        n = 0
    }
}

@Composable
internal fun LiveThumb(index: Int, p: CameraSave.Photo?, palette: Palette, effect: LoadEffect, sound: (Sfx?, Float) -> Unit,
                      picked: Boolean = false, bare: Boolean = false, onLongClick: (() -> Unit)? = null,
                      /** Any other picture (a 3D photo's tile) coming in the same way, instead of [p]'s Game Boy pixels. */
                      picture: ImageBitmap? = null, number: Boolean = true,
                      /** When it came in (uptime), if that can be before this tile was on screen: it goes on from there, or is just in. */
                      came: Long? = null, onClick: (() -> Unit)? = null) {
    // Opened big it's in a window over everything: nothing can fall into that.
    @Suppress("NAME_SHADOWING") val effect = if (bare && effect == LoadEffect.PARCEL) LoadEffect.PIXELS else effect
    val gb = LocalGbLook.current
    // Player: in its glass block from the start, like the finished album's; things fly onto the photo inside it.
    val cubed = LocalPlayerLook.current && !bare
    val ctr = LocalCtrLook.current && !bare
    var bounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val a = remember(index, p != null) { androidx.compose.animation.core.Animatable(if (p == null || effect == LoadEffect.PARCEL) 0f else FlyIn.along(came, effect)) }
    val whole by remember(a) { androidx.compose.runtime.derivedStateOf { a.value >= 1f } }
    // A present: nothing on its place before it, and its frame and number come out with the photo ([drawPresent]).
    val wrapped = ctr && effect == LoadEffect.PRESENT && !(whole && p != null)
    // Player: an empty block with a question mark until the photo's own is built in its place.
    Box { if (cubed && !(whole && p != null)) with(PlayerLook) { EmptyCube(100 + index, asks = true) { 1f - a.value } }
    Box(Modifier.fillMaxWidth().aspectRatio(128f / 112f).noGrid(!cubed)
        .then(if (effect.flies || effect == LoadEffect.PARCEL) Modifier.onGloballyPositioned {
            val r = androidx.compose.ui.geometry.Rect(it.localToRoot(Offset.Zero), Size(it.size.width.toFloat(), it.size.height.toFloat()))
            bounds = if (cubed) PlayerLook.photoSpot(r, it.findRootCoordinates().size.toSize()) else r } else Modifier)
        .graphicsLayer { if (picked && !gb && !ctr) { scaleX = 0.86f; scaleY = 0.86f } }
        // Player: no block before its photo: it's built as the picture comes in, the same way.
        .then(with(PlayerLook) { Modifier.cube(cubed, index, part = { val v = a.value; when {
            p != null && v >= 1f -> null
            p == null || effect == LoadEffect.PARCEL -> PlayerLook.BlockPart(alpha = 0f, photo = false)
            effect.flies -> { val nth = IntArray(FlyIn.N); FlyIn.order(index, effect == LoadEffect.BITS).forEachIndexed { k, b -> nth[b] = k }
                PlayerLook.BlockPart(cells = { v >= FlyIn.land(nth[it]) }, photo = false) }
            effect == LoadEffect.ROWS -> PlayerLook.BlockPart(from = 1f - (0 until 14).count { rowFall(v, it) >= 1f } / 14f, photo = false)
            effect == LoadEffect.SCANLINE -> PlayerLook.BlockPart(to = v, photo = false)
            else -> PlayerLook.BlockPart(alpha = v * v, photo = false) } }) })
        // The same outline as the finished album's photos, so nothing changes when the album takes over: in 3DS the
        // same print frame, square (the owner saw rounded, frameless tiles until a read was done).
        .then(when { bare || cubed -> Modifier; ctr -> with(CtrControls) { Modifier.print(picked, film = false) { if (wrapped && !picked) 0f else 1f } }.then(if (effect == LoadEffect.PRESENT) Modifier else Modifier.clipToBounds())
            else -> Modifier.clip(pxShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant).border(1.dp, MaterialTheme.colorScheme.outline, pxShape(6.dp)) })
        .then(if (onClick != null) Modifier.combinedClickable(onLongClickLabel = onLongClick?.let { tr("Select") }, onLongClick = onLongClick, onClick = onClick) else Modifier)
    ) {
        if (p != null) {
            // Every frame of every effect draws from ×3 pictures with smoothing, like the album: even pixels at any size.
            // Once in, the same even-pixel picture the album shows, so nothing changes when the album takes over.
            // A picture of its own is laid on the same ×3 grid (384 × 336), so every effect cuts it the same way.
            val pic = remember(picture) { picture?.asAndroidBitmap()?.let { android.graphics.Bitmap.createScaledBitmap(it.copy(android.graphics.Bitmap.Config.ARGB_8888, false), 128 * 3, 112 * 3, true) } }
            val even = remember(p, palette, pic) { pic?.asImageBitmap() ?: evenPixels(PhotoRenderer.render(p, palette)).asImageBitmap() }
            val sheet = remember(even) { TileSheet(even) }
            // Mosaic: the photo in ever smaller blocks. Fade: the camera's own fade-in, one shade step at a time.
            val mosaic = remember(p, palette, effect) {
                if (effect != LoadEffect.MOSAIC) emptyList() else {
                    val full = pic ?: PhotoRenderer.render(p, palette)
                    listOf(16, 8, 4, 2).map { b ->
                        val small = android.graphics.Bitmap.createScaledBitmap(full, 128 / b, 112 / b, true)
                        android.graphics.Bitmap.createScaledBitmap(small, 128 * 3, 112 * 3, false).asImageBitmap()
                    }
                }
            }
            val fades = remember(p, palette, effect, pic) {
                if (effect != LoadEffect.FADE) emptyList() else if (pic != null) (0..2).map { k -> tinted(pic, white = 1f - (k + 1) / 4f) } else (0..2).map { k ->
                    PhotoRenderer.render(CameraSave.Photo(p.index, p.slot, p.width, p.height,
                        ByteArray(p.pixels.size) { i -> minOf(p.pixels[i].toInt(), k).toByte() }, p.deleted, p.empty), palette).let { evenPixels(it) }.asImageBitmap()
                }
            }
            // Pop blinks the photo in with its shades swapped, like a Game Boy screen flashing.
            val inverted = remember(p, palette, effect) {
                if (effect != LoadEffect.OFF) null else pic?.let { tinted(it, invert = true) } ?: evenPixels(PhotoRenderer.render(p, palette.copy(colors = palette.colors.reversed()))).asImageBitmap()
            }
            val scatter = remember(index) {
                val r = java.util.Random(index * 104729L)
                FloatArray(224 * 3) { if (it % 3 == 2) r.nextFloat() * 0.4f else r.nextFloat() }
            }
            if (effect.flies) androidx.compose.runtime.DisposableEffect(index) {
                val mine = FlyIn.Flight(even, { bounds }, { a.value }, FlyIn.order(index, effect == LoadEffect.BITS), bits = effect == LoadEffect.BITS)
                FlyIn.flights[index] = mine
                onDispose { if (FlyIn.flights[index] === mine) FlyIn.flights.remove(index) }
            }
            // In the package until it has fallen onto this spot ([ParcelOverlay]).
            val spot = remember { { bounds } }
            val drop = remember(index, even) { if (effect == LoadEffect.PARCEL) Parcel.drop(index, even, spot) else null }
            if (drop != null) androidx.compose.runtime.DisposableEffect(drop) { Parcel.drops[index] = drop; onDispose { Parcel.leave(index, drop, spot) } }
            LaunchedEffect(index) {
                if (drop != null) {
                    kotlinx.coroutines.withTimeoutOrNull(9000) { androidx.compose.runtime.snapshotFlow { drop.down }.first { it } }
                    drop.down = true; a.snapTo(1f); return@LaunchedEffect
                }
                if (a.value >= 1f) return@LaunchedEffect
                var step = -1
                a.animateTo(1f, androidx.compose.animation.core.tween((loadFxMs(effect) * (1f - a.value)).toInt(), easing = androidx.compose.animation.core.LinearEasing)) {
                    when (effect) {
                        // A tick per tile row, climbing as the photo fills in.
                        LoadEffect.PIXELS -> { val row = (value * 14).toInt(); if (row != step && row < 14) { step = row; sound(null, row / 13f) } }
                        // A thunk each time a row lands.
                        LoadEffect.ROWS -> { val landed = (0 until 14).count { k -> rowFall(value, k) >= 1f }; if (landed != step && landed > 0) { step = landed; sound(Sfx.LAND, 0f) } }
                        LoadEffect.SHUFFLE -> if (step < 0) { step = 0; sound(Sfx.SWISH, 0f) }
                        // A swish, a tick each half turn, slower and slower.
                        LoadEffect.ZOOM -> { val k = ((ZOOM_TURN - zoomIn(value).second) / 180f).toInt(); if (step < 0) { step = 0; sound(Sfx.SWISH, 0f) } else if (k != step) { step = k; sound(null, k / 3f) } }
                        // Two shakes, and the pop when it opens.
                        LoadEffect.PRESENT -> { val k = if (value >= PRESENT_OPENS) 3 else if (value >= 0.36f) 2 else if (value >= 0.2f) 1 else 0
                            if (k != step) { step = k; when (k) { 1, 2 -> sound(null, 0.3f * k); 3 -> sound(Sfx.POP, 1f) } } }
                        LoadEffect.SMOOTH, LoadEffect.RANDOM_PHOTO, LoadEffect.RANDOM_READ, LoadEffect.PARCEL -> {}
                        LoadEffect.OFF -> { val k = popStep(value); if (k != step && k == 1) { step = k; sound(null, 1f) } }
                        LoadEffect.SPIRAL -> { val k = (value * 14).toInt(); if (k != step && k < 14) { step = k; sound(null, k / 13f) } }
                        LoadEffect.BLINDS -> { val k = (value * 8).toInt(); if (k != step && k < 8) { step = k; sound(null, k / 7f) } }
                        // A tick each few pieces landing, rising as the photo fills.
                        LoadEffect.FLY, LoadEffect.BITS -> { val k = (0 until FlyIn.N).count { value >= FlyIn.land(it) } / 7; if (k != step && k > 0) { step = k; sound(null, k / 8f) } }
                        // A tick per printed band, like the printer's head stepping the paper.
                        LoadEffect.PRINTER -> { val band = printerBand(value); if (band != step && band < 7) { step = band; sound(null, band / 6f) } }
                        LoadEffect.MOSAIC -> { val k = (value * 5).toInt().coerceAtMost(4); if (k != step) { step = k; sound(null, k / 4f) } }
                        LoadEffect.DISSOLVE -> { val k = (value * 10).toInt(); if (k != step && k < 10) { step = k; sound(null, k / 9f) } }
                        LoadEffect.FADE -> { val k = (value * 4).toInt().coerceAtMost(3); if (k != step) { step = k; sound(null, k / 3f) } }
                        LoadEffect.SCANLINE -> { val row = (value * 14).toInt(); if (row != step && row < 14) { step = row; sound(null, row / 13f) } }
                    }
                }
                if (effect != LoadEffect.PRESENT) sound(Sfx.POP, 0f)
            }
            // Fly in and Bits: each piece landing knocks the slot, harder as it fills; it sits still once the last one is in.
            // Game Boy jolts a whole photo pixel, the Player's glass block wobbles, the 3DS print gives a soft bounce.
            val glassLook = LocalPlayerLook.current; val softLook = LocalCtrLook.current
            Canvas(Modifier.matchParentSize().graphicsLayer {
                if (!effect.flies) return@graphicsLayer
                val v = a.value; val first = FlyIn.land(0)
                if (v < first || v >= 1f) return@graphicsLayer
                val landed = (0 until FlyIn.N).count { v >= FlyIn.land(it) }
                val hit = (landed / FlyIn.N.toFloat()).coerceIn(0.3f, 1f)
                val side = if (landed % 2 == 0) 1f else -1f
                when {
                    glassLook -> { rotationZ = side * 1.6f * hit; rotationY = -side * 4f * hit; cameraDistance = 12f * density }
                    softLook -> { val k = 1f + 0.035f * hit * (if (landed % 3 == 0) 1f else 0.4f); scaleX = k; scaleY = 2f - k }
                    else -> { val px = size.width / 128f; translationX = side * px * (if (hit > 0.6f) 2f else 1f); translationY = (if (landed % 4 == 0) px else 0f) }
                }
            }) {
                val v = a.value
                if (v >= 1f) {
                    drawImage(even, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
                    return@Canvas
                }
                val cw = size.width / 16f; val ch = size.height / 14f
                val px = size.width / 128f; val py = size.height / 112f
                fun tile(tx: Int, ty: Int, xf: Float, yf: Float) {
                    // Moving tiles step a whole photo pixel at a time, like Game Boy sprites (Shuffle, Rows drop).
                    val x = kotlin.math.round(xf / px) * px; val y = kotlin.math.round(yf / py) * py
                    sheet.add(tx * 24, ty * 24, 24, 24, x.roundToInt(), y.roundToInt(), (x + cw).roundToInt(), (y + ch).roundToInt())
                }
                when (effect) {
                    LoadEffect.PIXELS -> {
                        val shown = (v * 224).toInt().coerceAtMost(224)
                        for (i in 0 until shown) tile(i % 16, i / 16, i % 16 * cw, i / 16 * ch)
                        with(sheet) { flush() }
                        // The newest tiles glow for a moment, and a bright cursor sits where the next one goes.
                        for (i in maxOf(0, shown - 16) until shown) {
                            drawRect(Color.White.copy(alpha = 0.5f * (1f - (shown - i) / 16f)), Offset(i % 16 * cw, i / 16 * ch), Size(cw, ch))
                        }
                        if (shown < 224) drawRect(Color.White, Offset(shown % 16 * cw, shown / 16 * ch), Size(cw, ch))
                    }
                    LoadEffect.ROWS -> {
                        for (k in 0 until 14) {
                            val f = rowFall(v, k)
                            if (f <= 0f) continue
                            val row = 13 - k
                            val y = row * ch - (1f - f * f) * (row * ch + ch)
                            for (tx in 0 until 16) tile(tx, row, tx * cw, y)
                        }
                        with(sheet) { flush() }
                    }
                    LoadEffect.SHUFFLE -> {
                        for (i in 0 until 224) {
                            val q = ((v - scatter[i * 3 + 2]) / 0.6f).coerceIn(0f, 1f)
                            val e = 1f - (1f - q) * (1f - q) * (1f - q)
                            val tx = i % 16; val ty = i / 16
                            tile(tx, ty, (scatter[i * 3] * 15f + (tx - scatter[i * 3] * 15f) * e) * cw, (scatter[i * 3 + 1] * 13f + (ty - scatter[i * 3 + 1] * 13f) * e) * ch)
                        }
                        with(sheet) { flush() }
                    }
                    LoadEffect.PRINTER -> {
                        // Like the printer: the paper rises out of a slot at the bottom, top of the picture first,
                        // in 16-pixel bands, each a quick feed then a pause while the next band prints.
                        val band = printerBand(v); val within = ((v * 7f) - band).coerceIn(0f, 1f)
                        val fed = ((band + minOf(1f, within * 2.5f)) / 7f).coerceAtMost(1f)
                        val shownH = (112 * fed).roundToInt()
                        if (shownH > 0) {
                            val py = size.height / 112f
                            val top = size.height - shownH * py
                            drawImage(even, IntOffset(0, 0).x3(), IntSize(128, shownH).x3(), IntOffset(0, top.roundToInt()),
                                IntSize(size.width.roundToInt(), size.height.roundToInt() - top.roundToInt()), filterQuality = FilterQuality.Low)
                            // The slot's shadow along the bottom while it's still printing.
                            if (fed < 1f) drawRect(Color.Black.copy(alpha = 0.25f), Offset(0f, size.height - py), Size(size.width, py))
                        }
                    }
                    LoadEffect.MOSAIC -> {
                        val k = (v * 5).toInt().coerceAtMost(4)
                        val img = if (k < 4) mosaic.getOrNull(k) else even
                        if (img != null) drawImage(img, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
                    }
                    LoadEffect.DISSOLVE -> {
                        // Whole 8×8 tiles land in a random order, each with a quick flash: a Color writes its picture a tile at a time.
                        val px = size.width / 128f; val py = size.height / 112f
                        for (flash in listOf(false, true)) {
                            for (c in 0 until 224) {
                                val at = scatter[c * 3 + 2] * 2.2f
                                val q = ((v * 1.05f - at) / 0.12f)
                                if (q <= 0f || flash && q >= 1f) continue
                                val cx = c % 16 * 8; val cy = c / 16 * 8
                                val x0 = (cx * px).roundToInt(); val y0 = (cy * py).roundToInt()
                                if (flash) drawRect(Color.White.copy(alpha = 0.7f * (1f - q)), Offset(x0.toFloat(), y0.toFloat()), Size(8 * px, 8 * py))
                                else sheet.add(cx * 3, cy * 3, 24, 24, x0, y0, ((cx + 8) * px).roundToInt(), ((cy + 8) * py).roundToInt())
                            }
                            if (!flash) with(sheet) { flush() }
                        }
                    }
                    LoadEffect.FADE -> {
                        val k = (v * 4).toInt().coerceAtMost(3)
                        val img = if (k < 3) fades.getOrNull(k) else even
                        if (img != null) drawImage(img, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
                    }
                    LoadEffect.SCANLINE -> {
                        // A bright line sweeps down, drawing the photo one pixel row at a time.
                        val rows = (v * 112f).roundToInt().coerceIn(0, 112)
                        val py = size.height / 112f
                        if (rows > 0) drawImage(even, IntOffset(0, 0).x3(), IntSize(128, rows).x3(), IntOffset(0, 0),
                            IntSize(size.width.roundToInt(), (rows * py).roundToInt()), filterQuality = FilterQuality.Low)
                        if (rows < 112) {
                            drawRect(Color.White.copy(alpha = 0.9f), Offset(0f, rows * py), Size(size.width, py * 1.5f))
                            drawRect(Color.White.copy(alpha = 0.25f), Offset(0f, (rows - 3) * py), Size(size.width, py * 3f))
                        }
                    }
                    LoadEffect.SMOOTH -> drawImage(even, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                        alpha = (v * 1.6f).coerceIn(0f, 1f), filterQuality = FilterQuality.Low)
                    LoadEffect.OFF -> {
                        // In at once, no scaling (that would mix pixel sizes): a white flash, then a couple of
                        // blinks between the photo and its swapped shades.
                        val dst = IntSize(size.width.roundToInt(), size.height.roundToInt())
                        when (popStep(v)) {
                            0 -> {}
                            1 -> drawRect(Color.White)
                            2, 4 -> inverted?.let { drawImage(it, dstSize = dst, filterQuality = FilterQuality.Low) }
                            else -> drawImage(even, dstSize = dst, filterQuality = FilterQuality.Low)
                        }
                    }
                    LoadEffect.SPIRAL -> {
                        // Tiles laid down from the outside in, round and round.
                        val shown = (v * 1.15f * 224).toInt().coerceAtMost(224)
                        for (k in 0 until shown) { val i = SPIRAL_ORDER[k]; tile(i % 16, i / 16, i % 16 * cw, i / 16 * ch) }
                        with(sheet) { flush() }
                        if (shown in 1 until 224) { val i = SPIRAL_ORDER[shown - 1]; drawRect(Color.White.copy(alpha = 0.6f), Offset(i % 16 * cw, i / 16 * ch), Size(cw, ch)) }
                    }
                    // Still in the package, or falling: the tile stays empty.
                    LoadEffect.PARCEL -> {}
                    LoadEffect.PRESENT -> drawPresent(v, index, even)
                    LoadEffect.ZOOM -> { val (k, turn) = zoomIn(v)
                        rotate(turn) { val w = size.width * k; val h = size.height * k
                            drawImage(even, dstOffset = IntOffset(((size.width - w) / 2f).roundToInt(), ((size.height - h) / 2f).roundToInt()), dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)), filterQuality = FilterQuality.Low) } }
                    LoadEffect.FLY, LoadEffect.BITS -> {
                        // Only the pieces that have landed; the ones on their way are drawn by [FlyInOverlay].
                        val ord = FlyIn.order(index, effect == LoadEffect.BITS)
                        val bw = size.width / FlyIn.COLS; val bh = size.height / FlyIn.ROWS
                        for (k in 0 until FlyIn.N) if (v >= FlyIn.land(k)) {
                            val b = ord[k]; val tx = b % FlyIn.COLS; val ty = b / FlyIn.COLS
                            sheet.add(tx * 48, ty * 48, 48, 48, (tx * bw).roundToInt(), (ty * bh).roundToInt(), ((tx + 1) * bw).roundToInt(), ((ty + 1) * bh).roundToInt())
                        }
                        with(sheet) { flush() }
                    }
                    LoadEffect.BLINDS -> {
                        // Every 8-pixel band opens from its top edge at once, like slats turning.
                        val rows = (v * 1.1f * 8).toInt().coerceIn(0, 8)
                        val py = size.height / 112f
                        if (rows > 0) for (band in 0 until 14) {
                            val y0 = (band * 8 * py).roundToInt()
                            drawImage(even, IntOffset(0, band * 8).x3(), IntSize(128, rows).x3(), IntOffset(0, y0),
                                IntSize(size.width.roundToInt(), ((band * 8 + rows) * py).roundToInt() - y0), filterQuality = FilterQuality.Low)
                        }
                    }
                    LoadEffect.RANDOM_PHOTO, LoadEffect.RANDOM_READ -> drawImage(even, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
                }
            }
        }
        // An album place's number; the card's 3D photos have none (as their finished tiles).
        if (number && !wrapped) TileNumber("%02d".format(index + 1), Modifier.align(Alignment.BottomEnd))
        if (picked) PickedMark(ring = !cubed && !ctr)
    } }
}

/** How much deleted photos are darkened. */
internal const val DELETED_DIM = 0.42f

/** A 40 × 40 pixel X, 3 pixels thick, and the 1-pixel outline around it, in photo pixels. */
private val X_MASK = BooleanArray(1600) { i -> val x = i % 40; val y = i / 40; kotlin.math.abs(x - y) <= 1 || kotlin.math.abs(x + y - 39) <= 1 }
private val X_EDGE = BooleanArray(1600) { i ->
    val x = i % 40; val y = i / 40
    !X_MASK[i] && (-1..1).any { dy -> (-1..1).any { dx -> val xx = x + dx; val yy = y + dy; xx in 0..39 && yy in 0..39 && X_MASK[yy * 40 + xx] } }
}

/**
 * The deleted mark: a pixel X in the middle of a photo, drawn on the photo's own pixel grid (so it never looks
 * finer or blurrier than the photo), [rows] photo pixels lower (negative: higher).
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.pixelX(light: Color, dark: Color, rows: Int = 0) {
    val pw = size.width / 128f; val ph = size.height / 112f; val y = 36 + rows; val from = (-y).coerceIn(0, 40); if (from == 40) return
    val x0 = (44 * pw).roundToInt(); val y0 = ((y + from) * ph).roundToInt()
    drawImage(crossPic(light, dark), IntOffset(0, from), IntSize(40, 40 - from), IntOffset(x0, y0), IntSize((84 * pw).roundToInt() - x0, ((y + 40) * ph).roundToInt() - y0), filterQuality = FilterQuality.None)
}
/** The X as one picture, a pixel for a pixel: drawn square by square it was 460 draws for each deleted photo, every frame. */
private val crosses = HashMap<Pair<Color, Color>, androidx.compose.ui.graphics.ImageBitmap>()
private fun crossPic(light: Color, dark: Color) = crosses.getOrPut(light to dark) { val l = light.toArgb(); val d = dark.toArgb()
    android.graphics.Bitmap.createBitmap(IntArray(1600) { if (X_MASK[it]) l else if (X_EDGE[it]) d else 0 }, 40, 40, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap() }

/** Pop's steps: 0 nothing, 1 white flash, 2 swapped shades, 3 photo, 4 swapped, 5 photo. */
private fun popStep(v: Float) = when {
    v < 0.10f -> 0; v < 0.20f -> 1; v < 0.32f -> 2; v < 0.44f -> 3; v < 0.54f -> 4; else -> 5
}

/** The 16 × 14 photo tiles in spiral order, from the top-left corner inwards. */
private val SPIRAL_ORDER: IntArray = run {
    val out = ArrayList<Int>(224)
    var top = 0; var bottom = 13; var left = 0; var right = 15
    while (top <= bottom && left <= right) {
        for (x in left..right) out += top * 16 + x
        for (y in top + 1..bottom) out += y * 16 + right
        if (top < bottom) for (x in right - 1 downTo left) out += bottom * 16 + x
        if (left < right) for (y in bottom - 1 downTo top + 1) out += y * 16 + left
        top++; bottom--; left++; right--
    }
    out.toIntArray()
}

/** Which of the printer's 7 bands (16 pixel rows each) is feeding at [v]. */
private fun printerBand(v: Float) = (v * 7f).toInt().coerceIn(0, 7)

/** How far row [k] (0 = bottom row) has fallen at [v]: rows drop one after another and land, bottom first. */
private fun rowFall(v: Float, k: Int): Float {
    val fall = 0.22f
    return ((v - k * (1f - fall) / 13f) / fall).coerceIn(0f, 1f)
}

/** Source rectangles on the ×3 even-pixel pictures ([evenPixels]) the load-in effects draw from. */
private fun IntOffset.x3() = IntOffset(x * 3, y * 3)
private fun IntSize.x3() = IntSize(width * 3, height * 3)

/** A tile's number, or the hours it has left in the bin: a tag inside the corner, as far from the edge as the tile's other marks. */
@Composable
internal fun TileNumber(label: String, modifier: Modifier) {
    val style = MaterialTheme.typography.labelSmall
    Text(label, color = Color.White, maxLines = 1, softWrap = false,
        style = style.copy(lineHeight = style.fontSize, lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.None)),
        // The pixel font has its spacing right of and below each letter.
        modifier = modifier.padding(4.dp).background(Color(0x99000000)).then(if (LocalGbLook.current) Modifier.padding(start = 4.dp, end = 3.dp, top = 4.dp, bottom = 2.dp) else Modifier.padding(horizontal = 4.dp, vertical = 2.dp)))
}
