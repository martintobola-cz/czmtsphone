package cz.mts.phone.dialogs

import android.annotation.SuppressLint
import android.content.Context
import android.util.TypedValue
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.appcompat.app.AlertDialog
import cz.mts.base.dialogs.ConfirmationDialog
import cz.mts.base.extensions.*
import cz.mts.base.helpers.*
import cz.mts.phone.R
import cz.mts.phone.activities.SimpleActivity
import cz.mts.phone.databinding.DialogContactNotesBinding
import cz.mts.phone.helpers.*
import cz.mts.base.extensions.baseConfig as config

/**
 * Dialog s poznámkou ke kontaktu: záhlaví jako v [ContactCallHistoryDialog], pod ním nadpis,
 * dělicí čára a panel include_contact_notes (zavřít / smazat / upravit-uložit).
 *
 * Všechny cesty zavření (tlačítko Zavřít, ikonka notes_close, Zpět, klepnutí mimo dialog)
 * jdou přes [requestClose]: pokud je poznámka v edit módu a liší se od načtené, zeptáme se
 * "Uložit změny?" (Uložit / Zahodit). Klepnutí mimo tento dotaz nebo Zpět = zrušení dotazu,
 * uživatel zůstane v dialogu poznámky v edit režimu.
 *
 * Smazání: tlačítko koše je viditelné jen tehdy, když je uložená poznámka neprázdná.
 * Dotaz "Opravdu chcete smazat?" se při klepnutí mimo chová jako "Ne". Po "Ano" se zavře
 * dotaz i dialog s poznámkou.
 */
class ContactNotesDialog(
    private val activity: SimpleActivity,
    private val contactName: String,
    private val photoUri: String?,
    private val contactId: Long,
    private val contactSource: String?
) {

    private val binding = DialogContactNotesBinding.inflate(LayoutInflater.from(activity))
    private val notesUi get() = binding.notesWrapper          // IncludeContactNotesBinding
    private lateinit var dialog: AlertDialog

    private var notesEditing = false
    private var notesLoaded = false      // poznámka je načtená, lze editovat a mazat
    private var notesSaving = false      // probíhá ukládání
    private var notesOriginal = ""       // text naposledy načtený nebo uložený
    private var closed = false           // dialog je zavřený, async callbacky už nesahají na UI

    init {
        val primaryColor = activity.getProperPrimaryColor()
        val textColor = activity.getProperTextColor()

        binding.contactNotesName.apply {
            text = contactName
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, activity.getTextSize() * 1.1f)
        }
        binding.contactNotesTitle.setTextColor(primaryColor)

        fillAvatar()

        // panel s poznámkou: výška podle displeje, ať se do dialogu vejde i s klávesnicí
        notesUi.root.layoutParams = notesUi.root.layoutParams.apply {
            height = (activity.resources.displayMetrics.heightPixels * 0.37f).toInt()
        }
        arrayOf(notesUi.notesClose, notesUi.notesEdit, notesUi.notesDelete).forEach {
            it.applyColorFilter(primaryColor)
        }
        notesUi.notesInput.setTextColor(textColor)
        if (isQPlus()) notesUi.notesInput.verticalScrollbarThumbDrawable?.mutate()?.setTint(primaryColor)

        notesUi.notesClose.setOnClickListener { requestClose() }
        notesUi.notesEdit.setOnClickListener { if (notesEditing) saveNotesNow() else enterNotesEdit() }
        notesUi.notesDelete.setOnClickListener { deleteNotesNow() }

        setNotesEditable(false)          // výchozí stav = read only
        setActionsEnabled(false)         // do načtení poznámky nejde editovat ani mazat
        updateDeleteVisibility()         // do načtení je notesOriginal prázdné => koš skrytý

        dialog = AlertDialog.Builder(activity)
            .setView(binding.root)
            .setPositiveButton(R.string.dialog_close, null)   // klik se přepíše níže
            .setCancelable(false)                              // back a klepnutí mimo ošetříme sami
            .create()

        // pojistka, kdyby dialog zavřel někdo jiný (např. zničená aktivita): neuložený text do schránky
        dialog.setOnDismissListener {
            rescueEditedNotes()
            closed = true
        }

        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) requestClose()
                true
            } else false
        }

        dialog.show()
        dialog.window?.apply {
            clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

            watchOutsideTouch(this)
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { requestClose() }
        activity.styleDialog(dialog)

        loadNotes()
    }

    /**
     * Klepnutí mimo dialog: okno dostane ACTION_OUTSIDE a my ho pošleme do requestClose().
     * Nejde o klik, takže performClick() tu nemá smysl a lint varování potlačujeme.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun watchOutsideTouch(window: Window) {
        val outsideFlags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        window.setFlags(outsideFlags, outsideFlags)
        window.decorView.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                requestClose()
                true
            } else false
        }
    }

    private fun loadNotes() {
        if (contactId == 0L) return      // bez kontaktu není co načítat ani ukládat

        ContactNotesHelper.getNotesAsync(activity.applicationContext, contactId, contactSource) { notes ->
            activity.runOnUiThread {
                if (closed) return@runOnUiThread
                if (notes == null) {
                    notesLoaded = false
                    notesOriginal = ""
                    setNotesText("")
                    updateDeleteVisibility()
                    activity.toast(R.string.unknown_error_occurred)
                    return@runOnUiThread
                }
                notesLoaded = true
                notesOriginal = notes
                setNotesText(notes)
                setActionsEnabled(true)
                updateDeleteVisibility()
            }
        }
    }

    private fun setNotesText(text: String) {
        notesUi.notesInput.setText(text)
    }

    /** Edit a delete jsou aktivní až po načtení poznámky. */
    private fun setActionsEnabled(enabled: Boolean) {
        notesUi.notesEdit.apply { isEnabled = enabled; alpha = if (enabled) 1f else LOWER_ALPHA }
        notesUi.notesDelete.apply { isEnabled = enabled; alpha = if (enabled) 1f else LOWER_ALPHA }
    }

    /** Koš se zobrazí jen tehdy, když je co mazat (uložená poznámka není prázdná). */
    private fun updateDeleteVisibility() {
        notesUi.notesDelete.beVisibleIf(notesOriginal.isNotBlank())
    }

    /** Read only = pole nelze fokusovat, takže se neukáže kurzor ani klávesnice. Text jde dál scrollovat. */
    private fun setNotesEditable(editable: Boolean) {
        notesEditing = editable
        notesUi.notesInput.apply {
            isFocusable = editable
            isFocusableInTouchMode = editable
            isCursorVisible = editable
            if (editable) {
                requestFocus()
                setSelection(text?.length ?: 0)
            } else {
                clearFocus()
            }
        }
        notesUi.notesEdit.apply {
            setImageResource(if (editable) R.drawable.ic_save else R.drawable.ic_edit_file_inverse)
            contentDescription = activity.getString(if (editable) R.string.notes_save else R.string.notes_edit)
        }
    }

    private fun enterNotesEdit() {
        if (!notesLoaded) return
        setNotesEditable(true)
        notesUi.notesInput.post { showKeyboard() }
    }

    /** @param onSaved volá se po úspěšném uložení (např. zavření dialogu po "Uložit" v potvrzení). */
    private fun saveNotesNow(onSaved: (() -> Unit)? = null) {
        hideKeyboard()
        if (!notesLoaded || notesSaving) return
        val text = notesUi.notesInput.value

        notesSaving = true
        notesUi.notesEdit.isEnabled = false
        ContactNotesHelper.saveNotesAsync(activity.applicationContext, contactId, contactSource, text) { ok ->
            activity.runOnUiThread {
                notesSaving = false
                if (closed) return@runOnUiThread
                notesUi.notesEdit.isEnabled = true
                if (ok) {
                    notesOriginal = text
                    updateDeleteVisibility()
                    setNotesEditable(false)
                    onSaved?.invoke()
                } else {
                    activity.toast(R.string.unknown_error_occurred)
                }
            }
        }
    }

    private fun deleteNotesNow() {
        hideKeyboard()
        if (!notesLoaded || notesSaving) return
        if (notesOriginal.isBlank()) return      // pojistka: prázdná poznámka = nic se neděje

        ConfirmationDialog(
            activity,
            messageId = R.string.contact_notes_delete_confirm,
            cancelOnTouchOutside = true          // klepnutí mimo = "Ne", dotaz se jen zavře
        ) {
            performDelete()
        }
    }

    private fun performDelete() {
        ContactNotesHelper.saveNotesAsync(activity.applicationContext, contactId, contactSource, "") { ok ->
            activity.runOnUiThread {
                if (closed) return@runOnUiThread
                if (ok) {
                    notesOriginal = ""
                    setNotesText("")
                    updateDeleteVisibility()
                    setNotesEditable(false)      // před dismiss, ať rescueEditedNotes nic nekopíruje do schránky
                    dialog.dismiss()
                } else {
                    activity.toast(R.string.unknown_error_occurred)
                }
            }
        }
    }

    private fun hasUnsavedChanges() = notesEditing && notesUi.notesInput.value != notesOriginal

    /** Společný vstup pro všechny cesty zavření dialogu. */
    private fun requestClose() {
        if (closed || notesSaving) return
        hideKeyboard()

        if (!hasUnsavedChanges()) {
            dialog.dismiss()
            return
        }

        ConfirmationDialog(
            activity,
            messageId = R.string.contact_notes_save_changes,
            positive = R.string.contact_notes_save,
            negative = R.string.contact_notes_discard,
            cancelOnTouchOutside = true,         // klepnutí mimo / Zpět = zrušit dotaz, zůstaneme v edit režimu
            negativeCallback = { discardAndClose() }
        ) {
            saveNotesNow { dialog.dismiss() }    // při chybě ukládání dialog zůstane otevřený
        }
    }

    private fun discardAndClose() {
        setNotesText(notesOriginal)
        setNotesEditable(false)
        dialog.dismiss()
    }

    /** Neuložený text z editačního režimu zkopíruje do schránky a režim ukončí. Idempotentní. */
    private fun rescueEditedNotes() {
        if (!notesEditing || notesSaving) return
        val text = notesUi.notesInput.value
        if (text.isNotBlank() && text != notesOriginal) {
            activity.copyToClipboard(text)
        }
        setNotesText(notesOriginal)
        setNotesEditable(false)
    }

    private fun showKeyboard() {
        val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(notesUi.notesInput, InputMethodManager.SHOW_IMPLICIT)
    }

    // klávesnici schováváme přes okno dialogu, ne přes currentFocus aktivity
    private fun hideKeyboard() {
        val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(notesUi.notesInput.windowToken, 0)
    }

    private fun fillAvatar() {
        val avatarSizePx = when (activity.config.fontSize) {
            FONT_SIZE_SMALL -> activity.resources.getDimensionPixelSize(cz.mts.base.R.dimen.s_small_icon_size)
            FONT_SIZE_MEDIUM -> activity.resources.getDimensionPixelSize(cz.mts.base.R.dimen.l_middle_icon_size)
            FONT_SIZE_LARGE -> activity.resources.getDimensionPixelSize(cz.mts.base.R.dimen.xl_big_icon_size)
            FONT_SIZE_EXTRA_LARGE -> activity.resources.getDimensionPixelSize(cz.mts.base.R.dimen.xxl_extrabig_icon_size)
            else -> activity.resources.getDimensionPixelSize(cz.mts.base.R.dimen.xl_big_icon_size)
        }

        binding.contactNotesAvatar.layoutParams = binding.contactNotesAvatar.layoutParams.apply {
            width = avatarSizePx
            height = avatarSizePx
        }

        // photoUri prázdné => loadContactImage sám spadne na fallback ikonu
        SimpleContactsHelper(activity).loadContactImage(photoUri.orEmpty(), binding.contactNotesAvatar, contactName, null, false)
    }
}
