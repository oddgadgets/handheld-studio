package dev.oddgadgets.handheldstudio

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import java.util.Locale

/** The languages, by their own names and a [flag]. [code] is what's stored; "" = the phone's. [column]: where it is in words.txt. */
enum class Language(val code: String, val label: String, val flag: String, val column: Int) {
    PHONE("", "Phone language", "📱", 0), EN("en", "English", "🇬🇧", 0), ES("es", "Español", "🇪🇸", 1), NL("nl", "Nederlands", "🇳🇱", 3), DE("de", "Deutsch", "🇩🇪", 4), FR("fr", "Français", "🇫🇷", 5), PT("pt", "Português", "🇧🇷", 6), IT("it", "Italiano", "🇮🇹", 7), JA("ja", "日本語", "🇯🇵", 2);
    companion object { val COLUMNS = entries.maxOf { it.column } + 1 }
}

/**
 * The app's words in other languages. The code is written in English, and [tr] looks the finished English text up in
 * assets/words.txt where it's shown ([Text], in this file, stands in for Material's everywhere): so a text has one
 * place in the code and one line in the table, and one without a line is simply shown in English. A text with values
 * in it ("Read 9 photos from the cartridge.") is matched against its line ("Read {} photos from the cartridge."); several
 * sentences, or parts joined by " · ", are looked up one by one.
 */
object Words {
    /** Null in English. */
    private var table by mutableStateOf<Table?>(null)
    /** For dates and decimals: the app's language, never the phone's beside English texts. */
    val locale: Locale get() = table?.let { Locale.forLanguageTag(it.code) } ?: Locale.getDefault().takeIf { it.language == "en" } ?: Locale.ENGLISH

    /** [pick] = a [Language.code]. */
    fun load(ctx: Context, pick: String) {
        val code = pick.ifEmpty { ctx.resources.configuration.locales[0].language }
        if (code == (table?.code ?: "en")) return
        table = if (Language.entries.none { it.code == code } || code == "en") null
            else runCatching { ctx.assets.open("words.txt").bufferedReader().use { Table(code, it.readLines()) } }.getOrNull()
    }

    fun tr(text: String): String = table?.of(text) ?: text

    /** One language's half of words.txt. */
    class Table(val code: String, lines: List<String>) {
        private class Line(val english: String, val other: String, val parts: List<String>, val numbers: List<Boolean>) {
            val ink = parts.sumOf { it.length }
            /** [s]'s values, when it's this line. */
            val regex by lazy { Regex(buildString { append('^'); parts.forEachIndexed { k, p -> append(Regex.escape(p)); if (k < numbers.size) append(if (numbers[k]) "([\\d.,]+)" else "((?:(?!\\. | · ).)+?)") }; append('$') }, RegexOption.DOT_MATCHES_ALL) }
        }
        private val exact = HashMap<String, String>()
        private val shaped: List<Line>
        /** What was asked for lately: the same texts are drawn over and over. */
        private val seen = object : LinkedHashMap<String, String>(256, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 2000 }

        init {
            val at = Language.entries.firstOrNull { it.code == code }?.column ?: 0
            val some = ArrayList<Line>()
            for (l in lines) {
                if (l.startsWith("#") || l.isBlank()) continue
                val f = l.split('|'); if (f.size != Language.COLUMNS) continue
                if ('{' !in f[0]) exact[f[0]] = f[at]
                else some += Line(f[0], f[at], f[0].split(HOLE), HOLE.findAll(f[0]).map { it.value == "{#}" }.toList())
            }
            // The most telling line first: "{} photos deleted from {}." before "{} deleted from {}."
            shaped = some.sortedByDescending { it.ink }
        }

        @Synchronized fun of(text: String): String {
            seen[text]?.let { return it }
            val s = text.trim(); if (s.isEmpty() || s.none { it.isLetter() }) return text
            val out = text.substringBefore(s) + find(s) + text.substringAfter(s)
            seen[text] = out; return out
        }

        /** Null when there's no line for it (some texts are the same in both languages, so "unchanged" says nothing). */
        private fun known(s: String): String? = whole(s) ?: pieces(s) ?: small(s)
        private fun find(s: String): String = known(s) ?: s.also { if (it.any(Char::isLetter)) unknown?.add(it) }
        /** For the test: gathers what had no line, values too. */
        internal var unknown: MutableList<String>? = null

        /** A text put inside another starts small there ("Done: reading photos."). */
        private fun small(s: String): String? = if (!s[0].isLowerCase()) null else whole(s.replaceFirstChar { it.uppercaseChar() })?.replaceFirstChar { it.lowercaseChar() }

        /** Null when [s], as one, has no line. */
        private fun whole(s: String): String? {
            exact[s]?.let { return it }
            for (l in shaped) {
                if (!s.startsWith(l.parts.first()) || !s.endsWith(l.parts.last())) continue
                val m = l.regex.find(s) ?: continue
                val values = m.groupValues.drop(1).map { v -> if (v.none { it.isLetter() }) v else find(v) }
                // Only joins others ("{} and {}"): each has to be ours, or it would take half of somebody else's sentence.
                if (l.ink < 9 && l.parts.first().isEmpty() && l.parts.last().isEmpty() && m.groupValues.drop(1).any { v -> v.any { it.isLetter() } && known(v) == null }) continue
                var k = 0
                val out = StringBuilder(); var from = 0
                for (h in SLOT.findAll(l.other)) { out.append(l.other, from, h.range.first); from = h.range.last + 1
                    val n = h.groupValues[1].toIntOrNull()?.minus(1) ?: k++; val v = values.getOrElse(n) { "" }
                    // Only our own words melt into the one before, never somebody's title.
                    if (v == m.groupValues.getOrNull(n + 1)) out.append(v) else melt(out, v) }
                return out.append(l.other, from, l.other.length).toString()
            }
            return null
        }

        /** [v] after what's in [out]: "de" + "o cartucho" is "do cartucho" ([MELTS]). */
        private fun melt(out: StringBuilder, v: String) {
            val hit = MELTS[code]?.firstOrNull { (a, b, _) -> v.startsWith(b) && out.endsWith(a, ignoreCase = true) && (out.length == a.length || !out[out.length - a.length - 1].isLetter()) }
            if (hit == null) { out.append(v); return }
            val first = out[out.length - hit.first.length]; out.setLength(out.length - hit.first.length)
            out.append(if (first.isUpperCase()) hit.third.replaceFirstChar { it.uppercaseChar() } else hit.third).append(v, hit.second.length, v.length)
        }

        /** Sentences and " · " parts by themselves; the longest start that has a line first. */
        private fun pieces(s: String): String? {
            val cuts = CUT.findAll(s).toList()
            for (cut in cuts.asReversed()) {
                val head = s.substring(0, cut.range.first); val tail = s.substring(cut.range.last + 1)
                val a = whole(head)
                // Only the end is ours ("SONG · Damaged").
                if (a == null && cut !== cuts.first()) continue
                if (a == null && known(tail) == null) return null
                return (a ?: head) + (if (code == "ja" && a != null && a.last() in "。?!") "" else cut.value) + find(tail)
            }
            return null
        }
        private companion object {
            val HOLE = Regex("\\{#?\\}"); val SLOT = Regex("\\{(\\d?)\\}")
            /** By language: a small word, the article after it, and the two as one. */
            val MELTS: Map<String, List<Triple<String, String, String>>> = mapOf(
                "es" to listOf("de+el=del", "a+el=al"),
                "de" to listOf("von+dem=vom", "zu+dem=zum", "in+dem=im", "an+dem=am"),
                "fr" to listOf("de+le=du", "de+les=des", "à+le=au", "à+les=aux"),
                "pt" to listOf("de+o=do", "de+a=da", "de+os=dos", "de+as=das", "em+o=no", "em+a=na", "em+os=nos", "em+as=nas", "por+o=pelo", "por+a=pela", "a+o=ao", "de+esse=desse", "em+esse=nesse", "de+este=deste", "em+este=neste", "de+esta=desta", "em+esta=nesta", "de+estas=destas"),
                "it" to listOf("di+il=del", "di+la=della", "da+il=dal", "da+la=dalla", "in+il=nel", "in+la=nella", "su+il=sul", "su+la=sulla", "a+il=al", "a+la=alla"),
            ).mapValues { (_, l) -> l.map { it.split('+', '=').let { (a, b, c) -> Triple("$a ", "$b ", "$c ") } } }
            val CUT = Regex("(?<=[.?!…:]) | · |\\n")
        }
    }
}

fun tr(text: String): String = Words.tr(text)

/** Material's Text, in the reader's language. [own] = somebody's own words (a comment, a song's name), left as they are. */
@Composable
fun Text(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: TextUnit = TextUnit.Unspecified, fontStyle: FontStyle? = null, fontWeight: FontWeight? = null,
         fontFamily: FontFamily? = null, letterSpacing: TextUnit = TextUnit.Unspecified, textDecoration: TextDecoration? = null, textAlign: TextAlign? = null, lineHeight: TextUnit = TextUnit.Unspecified,
         overflow: TextOverflow = TextOverflow.Clip, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE, minLines: Int = 1, onTextLayout: ((TextLayoutResult) -> Unit)? = null,
         style: TextStyle = androidx.compose.material3.LocalTextStyle.current, own: Boolean = false) =
    androidx.compose.material3.Text(if (own) text else tr(text), modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight, fontFamily = fontFamily,
        letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign, lineHeight = lineHeight, overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines, onTextLayout = onTextLayout, style = style)
