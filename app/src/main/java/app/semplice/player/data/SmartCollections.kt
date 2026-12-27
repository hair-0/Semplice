package app.semplice.player.data

import app.semplice.player.library.searchPattern
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlin.math.min
import kotlin.random.Random

internal fun SmartRule.validate() {
    require(id.isNotBlank() && id.length <= 128 && name.isNotBlank() && name.length <= 100)
    require(query.length <= 200 && artist.length <= 200)
    require(language.isEmpty() || language.matches(Regex("[a-z]{2,3}(-Hans|-Hant)?")))
    require(minYear in 0..9999 && maxYear in 0..9999 && (maxYear == 0 || maxYear >= minYear))
    require(minPlays in 0..1_000_000 && recentDays in 0..3650)
}

private suspend fun <T> matchRule(rule: SmartRule, day: Long,
    read: suspend (String, String, String, Int, Int, Boolean, Int, Long, Long) -> T,
): T = withContext(Dispatchers.Default) {
    rule.validate()
    read(searchPattern(rule.query), searchPattern(rule.artist), rule.language, rule.minYear, rule.maxYear,
        rule.favorites, rule.minPlays, if (rule.recentDays > 0) day - rule.recentDays + 1 else 0, day)
}

internal suspend fun FeatureDao.smartIds(rule: SmartRule, day: Long = LocalDate.now().toEpochDay()) =
    matchRule(rule, day, ::matches)

internal suspend fun FeatureDao.smartCount(rule: SmartRule, day: Long = LocalDate.now().toEpochDay()) =
    matchRule(rule, day, ::matchCount)

internal data class MixCandidate(val id: String, val artist: String, val favorite: Boolean, val plays: Long, val lastDay: Long)
@Serializable internal enum class MixReason { FAVORITE, ARTIST, RETURN, DISCOVER }
@Serializable internal data class MixPick(val id: String, val reason: MixReason)
@Serializable internal data class DailyMix(val day: Long, val history: Boolean, val picks: List<MixPick>)

/** Stable for a given local day. Mix familiar music with unplayed tracks and limit repeated artists. */
internal fun dailyPicks(rows: List<MixCandidate>, day: Long, limit: Int = 24): List<MixPick> {
    if (rows.isEmpty() || limit <= 0) return emptyList()
    val knownArtists = rows.asSequence().filter { it.favorite || it.plays > 1 }
        .map { it.artist.trim().lowercase(Locale.ROOT) }.filter { it.isNotBlank() && it != "<unknown>" }.toHashSet()
    data class Score(val pick: MixPick, val artist: String, val rank: Double)
    val random = Random(day)
    val ranked = rows.map { row ->
        val artist = row.artist.trim().lowercase(Locale.ROOT)
        val reason = when {
            row.favorite -> MixReason.FAVORITE
            row.plays == 0L && artist in knownArtists -> MixReason.ARTIST
            row.plays > 0 -> MixReason.RETURN
            else -> MixReason.DISCOVER
        }
        val preference = when (reason) {
            MixReason.FAVORITE -> .23
            MixReason.ARTIST -> .20
            MixReason.RETURN -> .05 + min(row.plays, 10) * .007
            MixReason.DISCOVER -> .10
        }
        Score(MixPick(row.id, reason), artist.ifBlank { row.id },
            random.nextDouble() + preference - (if (row.lastDay >= day - 1) .65 else 0.0))
    }.sortedByDescending { it.rank }
    val picked = LinkedHashMap<String, MixPick>()
    val counts = HashMap<String, Int>()
    for (max in listOf(2, 4, limit)) {
        for (row in ranked) {
            if (picked.size == limit) return picked.values.toList()
            val count = counts[row.artist] ?: 0
            if (count < max && picked.putIfAbsent(row.pick.id, row.pick) == null) counts[row.artist] = count + 1
        }
    }
    return picked.values.toList()
}
