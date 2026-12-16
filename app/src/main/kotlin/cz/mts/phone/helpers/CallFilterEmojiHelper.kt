package cz.mts.phone.helpers

import android.content.Intent
import android.net.Uri
import cz.mts.base.activities.BaseSimpleActivity
import cz.mts.base.extensions.toast
import cz.mts.base.helpers.PhoneNumberHelper.normalizeDigitsOnly
import cz.mts.phone.R
import cz.mts.phone.models.CallFilterResult
import cz.mts.phone.models.RatingResult
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

fun categoryToEmoji(sLabel: String, sStatus: String, bRetBlankString: Boolean = false): String {
        val statusEmoji = when (sStatus.trim().lowercase()) {
            "spam" -> "⛔"
            "safe" -> "🟢"
            else -> ""
        }
        val labelEmoji = when (sLabel.trim().lowercase()) {
            "scam" -> "🎣"
            "telemarketing", "surveys" -> "🗣️"
            "silent_call" -> "🤖"
            "financial_services" -> "💰"
            "debt_collection" -> "🥊"
            "business" -> "🏢"
            "retail" -> "🛒"
            "personal_blacklist" -> "📓"
            //"private_number" -> "🕶️"
            else -> ""
        }

        val result = statusEmoji + labelEmoji
            //listOf(statusEmoji, labelEmoji)
           // .filter { it.isNotBlank() }
           // .joinToString(",")

        return if (!bRetBlankString) result.ifBlank { "❔" } else result
    }

    fun checkNumberForRating(result: CallFilterResult, number: String, bRecent: Boolean): RatingResult {

        //result.spamCheckSource:
        //0 = default
        //1 = callfilter.app
        //2 = shouldIAnswer/muzutozvednout
        //3 = bPhoneBlockNet

        //error výsledek
        if (!result.ok) return RatingResult("💥😕", false, -999)

        val sRetNumber = normalizeDigitsOnly(result.normalizedNumber, false)
        val sVstupniNumber = normalizeDigitsOnly(number, false)
        val isSpam = (result.status.trim().lowercase() == "spam")
        var iSpamCheckSource = if (isSpam) result.spamCheckSource
                               else 0

        //vstupní anebo vrácené číslo je prázdné
        if (sVstupniNumber.isBlank() || sRetNumber.isBlank()) {
            return RatingResult("∅😕", false, 0)
        }

        //vstupní a vrácené číslo si nejsou podobné
        if (!sRetNumber.contains(sVstupniNumber) && !sVstupniNumber.contains(sRetNumber)) {
            return RatingResult("≠😕", false, 0)
        }

        // čísla si odpovídají takže vyhodnotíme
        val callFilterEmoji = categoryToEmoji(result.label, result.status, true)
        val pos = result.iResultPositive
        val neg = result.iResultNegative
        val neu = result.iResultNeutral
        val total = pos + neg + neu

        var bSpam = false
        val sRetText: String

        when {
            //1. je to spam a známe labelEmoji
            isSpam && callFilterEmoji.isNotBlank() -> {
                sRetText = callFilterEmoji
                bSpam = true
            }
            //2. alespoň 2 hodnocení a pozitivní převažuje nad negativním+neutrálním
            (total > 1) && (pos > (neg + neu)) -> {
                sRetText = " 🟢 ${pos}x"
                iSpamCheckSource = result.spamCheckSource
            }
            //3. alespoň 2 hodnocení a negativní převažuje nad pozitivním+neutrálním
            (total > 1) && (neg > (pos + neu)) -> {
                sRetText = " ⛔ ${neg}x"
                bSpam = true
            }
            //4. nedá se jednoznačně určit
            //(total > 1) && ((neg + pos) > 0) -> {
            //    sRetText = " ⛔ ${neg}x, 🟢 ${pos}x"
            //}
            //5. dáme hodnocení Callfilter.app
            else -> {
                sRetText = categoryToEmoji(result.label, result.status)
            }
        }


        return if (!bRecent) RatingResult(sRetText, (bSpam || isSpam), iSpamCheckSource)
        else when {
            iSpamCheckSource == 1 -> RatingResult(categoryToEmoji(result.label, result.status), true, iSpamCheckSource)
            bSpam -> RatingResult("⛔", true, iSpamCheckSource)
            else -> RatingResult("", false, iSpamCheckSource)
        }
    }

fun openSpamNumberWeb (activity : BaseSimpleActivity, iSpamCheckSource: Int, sPhoneNumber : String)
{

    val url = when (iSpamCheckSource) {
        1 -> "https://callfilter.app/" + normalizeDigitsOnly(sPhoneNumber, false)

        2 -> "https://www.muzutozvednout.cz/search?q=" + URLEncoder.encode(
            sPhoneNumber.filter { it.isDigit() || it == '+' },
            StandardCharsets.UTF_8.toString()
        )

        3 -> "https://phoneblock.net/phoneblock/nums/" + normalizeDigitsOnly(
            sPhoneNumber,
            true
        )

        else -> ""
    }

    if (url.isNotBlank() && sPhoneNumber.isNotBlank()) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            if (!activity.isFinishing && !activity.isDestroyed)  activity.startActivity(intent)
        } catch (e: Exception) {
            activity.toast(e.message.toString())
        }
    }
    else activity.toast(R.string.unknown_error_occurred)
}
