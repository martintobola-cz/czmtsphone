package cz.mts.phone.dialogs

import android.view.LayoutInflater
import androidx.appcompat.app.AlertDialog
import cz.mts.base.activities.BaseSimpleActivity
import cz.mts.base.extensions.*
import cz.mts.base.helpers.PhoneNumberHelper.toE164OrNull
import cz.mts.base.models.BlockedNumber
import cz.mts.phone.R
import cz.mts.phone.databinding.DialogAddBlockedNumberBinding

/**
 * Necompose náhrada za dřívější Compose dialog AddOrEditBlockedNumberAlertDialog.
 * Pokud v projektu existuje jiný, propracovanější (Compose) dialog, který chcete zachovat,
 * lze místo tohoto zavolat ten - tady jde jen o minimální plně View-based variantu,
 * aby byla ManageBlockedNumbersActivity kompletně necompose.
 *
 * blockedNumber == null -> přidání nového čísla
 * blockedNumber != null -> úprava / možnost odblokovat (tlačítko unblock)
 *
 * onDelete/onSave pracují rovnou s číslem jako String, protože Context.addBlockedNumber(number: String)
 * a Context.deleteBlockedNumber(number: String) v cz.mts.base.extensions berou String, ne BlockedNumber.
 */
class AddOrEditBlockedNumberDialog private constructor(
    private val activity: BaseSimpleActivity,
    private val blockedNumber: BlockedNumber?,
    private val onDelete: (String) -> Unit,
    private val onSave: (String) -> Unit,
    private val filterQuery: String? = null,
) {

    // Zachováno původní veřejné API pro přidávání a editaci.
    constructor(
        activity: BaseSimpleActivity,
        blockedNumber: BlockedNumber?,
        onDelete: (String) -> Unit,
        onSave: (String) -> Unit,
    ) : this(activity, blockedNumber, onDelete, onSave, null)

    companion object {
        fun showFilter(
            activity: BaseSimpleActivity,
            currentQuery: String,
            onFilter: (String) -> Unit,
        ) {
            AddOrEditBlockedNumberDialog(activity, null, {}, onFilter, currentQuery)
        }
    }

    init {
        val binding = DialogAddBlockedNumberBinding.inflate(LayoutInflater.from(activity))
        binding.addBlockedNumberEdittext.setText(filterQuery ?: blockedNumber?.number.orEmpty())
        if (filterQuery != null) {
            binding.addBlockedNumberHelperText.setText(R.string.filter_blocked_numbers_helper_text)
        }

        val properTextColor = activity.getProperTextColor()
        binding.addBlockedNumberEdittext.setTextColor(properTextColor)
        binding.addBlockedNumberHelperText.setTextColor(properTextColor)

        // ikona pro vymazání textu: obarvená dle barvy textu
        binding.addBlockedNumberClear.apply {
            setColorFilter(activity.getProperPrimaryColor())
            setOnClickListener {
                binding.addBlockedNumberEdittext.text?.clear()
                binding.addBlockedNumberEdittext.requestFocus()
            }
        }

        val builder = AlertDialog.Builder(activity)
            .setView(binding.root)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)

        if (blockedNumber != null) {
            builder.setNeutralButton(R.string.unblock, null)
        }

        val dialog = builder.create()

        dialog.show()
        activity.styleDialog(dialog)
        // obarví outlined box (rámeček, kurzor) stejně jako v ShizukuAuthKeyActivity
        activity.updateTextColors(binding.root)

        // focus do pole, klávesnice hned a kurzor na konci případného textu
        dialog.showKeyboard(binding.addBlockedNumberEdittext)

        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            val rawInput = binding.addBlockedNumberEdittext.text.toString()
            if (filterQuery != null) {
                // Filtr přijímá libovolný text včetně prázdného vstupu.
                onSave(rawInput.trim())
                dialog.dismiss()
                return@setOnClickListener
            }

// beze změny jen zavřít, takže starý nevalidní záznam jde v klidu potvrdit
            if (blockedNumber != null && rawInput.trim() == blockedNumber.number) {
                dialog.dismiss()
                return@setOnClickListener
            }

            val number = toBlockedNumberValueOrNull(rawInput, activity.appLocaleCountry())
            if (number == null) {
                val isMask = rawInput.any { it == '*' || it == '?' || it == '!' }
                activity.toast(if (isMask) R.string.block_error_string_value else R.string.blocked_number_invalid)
                return@setOnClickListener
            }

            onSave(number)
            dialog.dismiss()
        }

        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            blockedNumber?.number?.let(onDelete)
            dialog.dismiss()
        }
    }
}

/**
 * Hodnota k uložení, null = neplatný vstup. Povolená je maska (* ?, případně negativní "!...")
 * nebo platné číslo s "+" (uloží se jako E.164). Oddělovače se zahodí, jiné znaky jsou chyba.
 */
private fun toBlockedNumberValueOrNull(raw: String, defaultRegion: String): String? {
    val value = raw.trim().filterNot { it in " -()./" }
    // "!" jen na začátku, "+" jen na začátku nebo hned za "!"
    if (!value.matches(Regex("!?\\+?[0-9*?]+"))) return null
    // samotné "*" by blokovalo vše
    if (value.none { it in '0'..'9' }) return null

    if (value.startsWith("!")) return value.takeIf { it.isValidNegativeBlockedNumberRule() }
    if (value.any { it == '*' || it == '?' }) return value

    // přesné číslo jen s "+", ať se nedomýšlí země
    if (!value.startsWith("+")) return null
    return toE164OrNull(value, null, defaultRegion)
}
