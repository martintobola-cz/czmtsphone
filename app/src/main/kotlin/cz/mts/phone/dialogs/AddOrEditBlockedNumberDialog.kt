package cz.mts.phone.dialogs

import android.view.LayoutInflater
import androidx.appcompat.app.AlertDialog
import cz.mts.base.activities.BaseSimpleActivity
import cz.mts.base.extensions.getProperPrimaryColor
import cz.mts.base.extensions.getProperTextColor
import cz.mts.base.extensions.isValidNegativeBlockedNumberRule
import cz.mts.base.extensions.showKeyboard
import cz.mts.base.extensions.styleDialog
import cz.mts.base.extensions.toast
import cz.mts.base.extensions.updateTextColors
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

            // plná klávesnice umožní zadat cokoliv; povolené jsou jen číslice, wildcardy * ?,
            // "+" na začátku a "!" na začátku (negativní pravidlo, např. !+420* = zablokuj vše, co nezačíná +420)
            val number = sanitizeBlockedNumberInput(rawInput)
            if (!isValidBlockedNumberInput(number)) {
                activity.toast(R.string.block_error_string_value)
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
 * Nechá jen ASCII číslice, wildcardy * ?, "!" (jen jako první znak) a "+" (jen na začátku,
 * případně hned za "!"). Mezery, pomlčky a ostatní znaky zahodí.
 */
private fun sanitizeBlockedNumberInput(raw: String): String {
    val sb = StringBuilder()
    for (c in raw.trim()) {
        when (c) {
            in '0'..'9', '*', '?' -> sb.append(c)
            '!' if sb.isEmpty() -> sb.append(c)
            '+' if (sb.isEmpty() || sb.toString() == "!") -> sb.append(c)
        }
    }
    return sb.toString()
}

/**
 * Negativní pravidlo musí obsahovat aspoň jednu číslici a aspoň jeden wildcard * nebo ?
 * (viz isValidNegativeBlockedNumberRule), ostatní vstupy aspoň číslici nebo wildcard
 * (samotné "+" se nikdy neuloží).
 */
private fun isValidBlockedNumberInput(value: String): Boolean {
    if (value.startsWith("!")) return value.isValidNegativeBlockedNumberRule()
    return value.any { it in '0'..'9' || it == '*' || it == '?' }
}
