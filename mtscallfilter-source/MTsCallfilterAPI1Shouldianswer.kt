package cz.mts.callfilter

import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.Locale

data class Ratings(
    val number: String,
    val negative: Int,
    val neutral: Int,
    val positive: Int,
)

private enum class Vote { NEGATIVE, NEUTRAL, POSITIVE }

private fun fold(text: String): String = Normalizer.normalize(
    text.trim().lowercase(Locale.ROOT), Normalizer.Form.NFD
).replace(Regex("\\p{M}+"), "")

// Fallback for localized labels when a machine-readable CSS class is absent.
private fun voteFromLabel(text: String): Vote? {
    val label = fold(text)
    return when {
        label.startsWith("neg") || label.startsWith("\u043e\u0442\u0440\u0438\u0446") -> Vote.NEGATIVE
        label.startsWith("neu") || label.startsWith("\u043d\u0435\u0439\u0442\u0440") ||
                label.startsWith("semleges") -> Vote.NEUTRAL
        label.startsWith("poz") || label.startsWith("pos") ||
                label.startsWith("\u043f\u043e\u043b\u043e\u0436") -> Vote.POSITIVE
        else -> null
    }
}

private fun voteFromClass(element: Element): Vote? = when {
    element.hasClass("negative") -> Vote.NEGATIVE
    element.hasClass("neutral") -> Vote.NEUTRAL
    element.hasClass("positive") -> Vote.POSITIVE
    else -> null
}

// New layout ("design b"): tone classes t-neg / t-neu / t-pos.
private fun voteFromTone(element: Element): Vote? = when {
    element.hasClass("t-neg") -> Vote.NEGATIVE
    element.hasClass("t-neu") -> Vote.NEUTRAL
    element.hasClass("t-pos") -> Vote.POSITIVE
    else -> null
}

private fun toRatings(number: String, votes: Map<Vote, Int>) = Ratings(
    number, votes[Vote.NEGATIVE] ?: 0, votes[Vote.NEUTRAL] ?: 0,
    votes[Vote.POSITIVE] ?: 0
)

private val listCount = Regex("^([0-9]+)\\s*[xX\u00d7]\\s*(.*)$")
private val leadingInt = Regex("^([0-9]+)\\b")

// New layout: <div class="stats"> ... <ul class="leg"><li class="t-pos">0 positive</li>...
// Language independent thanks to the t-* classes; the label is only a fallback.
private fun parseStatsBlock(doc: Document, number: String, total: Int?): Ratings? {
    val items = doc.select("div.stats ul.leg > li")
    if (items.isEmpty()) return null

    val votes = mutableMapOf<Vote, Int>()
    for (li in items) {
        val text = li.text().trim()
        val count = leadingInt.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val vote = voteFromTone(li)
            ?: voteFromLabel(text.replace(leadingInt, "").trim())
            ?: return null
        if (votes.put(vote, count) != null) return null
    }

    // Cross-check against JSON-LD ratingCount when it is available.
    if (total != null && votes.values.sumOf { it.toLong() } != total.toLong()) return null
    return toRatings(number, votes)
}

// Previous CZ/SK layout, also usable on regional sites with the same structure.
private fun parseRatingList(doc: Document, number: String): Ratings? {
    val rows = doc.select("div.description div.ratings ul li")
    if (rows.isEmpty()) return null
    val votes = mutableMapOf<Vote, Int>()
    for (row in rows) {
        val match = listCount.matchEntire(row.text().trim()) ?: return null
        val count = match.groupValues[1].toIntOrNull() ?: return null
        val vote = voteFromClass(row)
            ?: row.selectFirst(".score")?.let(::voteFromClass)
            ?: voteFromLabel(match.groupValues[2]) ?: return null
        if (votes.put(vote, count) != null) return null
    }
    return toRatings(number, votes)
}

// Aggregate ratingValue is an average, not a count per rating type.
private fun aggregateCount(doc: Document): Int? {
    for (script in doc.select("script[type=application/ld+json]")) {
        val aggregate = try {
            JSONObject(script.data()).optJSONObject("aggregateRating")
        } catch (_: Exception) {
            null
        } ?: continue
        val count = aggregate.optInt("ratingCount", -1)
        if (count >= 0) return count
    }
    return null
}

// Old layout: count actual reviews, only when all ratings are present.
private fun parseCompleteReviews(doc: Document, number: String, total: Int?): Ratings? {
    if (total == null || total <= 0) return null
    val reviews = doc.select("div.containerReviews div.review[data-reviewid]")
    if (reviews.size != total || reviews.map { it.attr("data-reviewid") }.distinct().size != total) {
        return null
    }
    val votes = mutableMapOf<Vote, Int>()
    for (review in reviews) {
        val score = review.selectFirst("div.score") ?: return null
        val vote = voteFromClass(score) ?: return null
        votes[vote] = (votes[vote] ?: 0) + 1
    }
    return toRatings(number, votes)
}

private val englishCount = Regex(
    "\\b(single|one|[0-9]+)\\s+users?\\s+(?:rated\\s+it\\s+)?as\\s+(negative|neutral|positive)\\b",
    RegexOption.IGNORE_CASE
)

// Old English summary, including counts that can exceed the first page of reviews.
private fun parseEnglishSummary(doc: Document, number: String, total: Int?): Ratings? {
    val summary = doc.selectFirst("div.mainInfo div.infox")?.text() ?: return null
    val votes = mutableMapOf<Vote, Int>()
    for (match in englishCount.findAll(summary)) {
        val count = match.groupValues[1].toIntOrNull() ?: 1
        val vote = voteFromLabel(match.groupValues[2]) ?: return null
        if (votes.put(vote, count) != null) return null
    }
    if (votes.isEmpty() || total == null || votes.values.sumOf { it.toLong() } != total.toLong()) {
        return null
    }
    return toRatings(number, votes)
}

// Old regional summaries with adjacent bold count / rating labels.
private fun parseBoldSummary(doc: Document, number: String, total: Int?): Ratings? {
    if (total == null || total <= 0) return null
    val fields = doc.select("div.mainInfo div.infox strong")
    val votes = mutableMapOf<Vote, Int>()
    for (i in 1 until fields.size) {
        val vote = voteFromLabel(fields[i].text()) ?: continue
        val count = fields[i - 1].text().trim().toIntOrNull() ?: continue
        if (count < 0 || votes.put(vote, count) != null) return null
    }
    if (votes.isEmpty() || votes.values.sumOf { it.toLong() } != total.toLong()) return null
    return toRatings(number, votes)
}

// null = page could not be parsed; zero counts = genuinely unrated number.
// CallFilterProvider already has a null / Parsing error branch.
fun extractRatings(html: String): Ratings? {
    val doc = Jsoup.parse(html)
    val number = (doc.selectFirst("p.num")?.ownText()                  // new layout
        ?: doc.selectFirst("div.mainInfo div.number")?.ownText())      // old layout
        ?.trim().orEmpty()
    if (number.isBlank() || number.none { it.isDigit() }) return null

    val total = aggregateCount(doc)
    parseStatsBlock(doc, number, total)?.let { return it }
    parseRatingList(doc, number)?.let { return it }
    parseCompleteReviews(doc, number, total)?.let { return it }
    parseEnglishSummary(doc, number, total)?.let { return it }
    parseBoldSummary(doc, number, total)?.let { return it }

    // Unrated number: old layout (score.unknown) or new layout (verdict t-unk).
    val oldUnknown = doc.selectFirst("div.mainInfo div.mainInfoHeader div.score")
        ?.hasClass("unknown") == true &&
            doc.select("div.containerReviews div.review[data-reviewid]").isEmpty()
    val newUnknown = doc.selectFirst("div.verdict.t-unk") != null &&
            doc.select("li.review[data-reviewid]").isEmpty()
    if ((oldUnknown || newUnknown) && (total == null || total == 0)) {
        return Ratings(number, 0, 0, 0)
    }
    return null
}

// Preserve the existing request and let the web server select the regional site.
fun formatForUrl(input: String): String {
    val cleaned = input.filter { it.isDigit() || it == '+' }
    return URLEncoder.encode(cleaned, StandardCharsets.UTF_8.toString())
}