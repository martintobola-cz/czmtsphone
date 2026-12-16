@file:Suppress("RemoveRedundantQualifierName")
package cz.mts.phone.activities

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telephony.SubscriptionManager
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import cz.mts.base.activities.BaseSimpleActivity
import cz.mts.base.extensions.*
import cz.mts.base.helpers.DebugFlag.iSaveDebugMode
import cz.mts.base.helpers.PhoneNumberHelper.areSamePhoneNumber
import cz.mts.base.helpers.PhoneNumberHelper.getCountryAndDescriptionWithFlag
import cz.mts.base.helpers.PhoneNumberHelper.normalizeDigitsOnly
import cz.mts.base.helpers.PhoneNumberHelper.normalizeRegionOrNull
import cz.mts.base.helpers.PhoneNumberHelper.numberForRecents
import cz.mts.base.helpers.PhoneNumberHelper.toE164OrNull
import cz.mts.base.helpers.SimpleContactsHelper
import cz.mts.base.models.PhoneNumber
import cz.mts.base.models.contacts.Contact
import cz.mts.phone.R
import cz.mts.phone.extensions.areMultipleSIMsAvailable
import cz.mts.phone.extensions.getAvailableSIMCardLabels
import cz.mts.phone.extensions.startContactDetailsIntentID
import cz.mts.phone.extensions.telecomManager2
import cz.mts.phone.helpers.*
import cz.mts.phone.models.RecentCall
import java.text.Normalizer
import cz.mts.base.extensions.baseConfig as config

object mtsGlobalAll {
    @Volatile var bSimAccountsChecked : Boolean = false
    @Volatile var bShowDialog : Boolean = false
    @Volatile var bisUnknown : Boolean = false
    @Volatile var bNameIsContact : Boolean = false
    @Volatile var sSaveNumber: String = ""
    @Volatile var sSaveFormattedNumber: String = ""
    @Volatile var sSaveName: String = ""
    @Volatile var iSaveSim : Int = 0
    @Volatile var iSaveSimRecentBase : Int = -1   // SIM, přes kterou recent hovor probíhal (pro přepínání čísel v dialogu)
    @Volatile var iSaveSimIfForced : Int = 0
    @Volatile var sSaveNumberType : String = "" //mobil, work...
    @Volatile var sSaveCallType: String = ""  //"příchozí / odchozí ...
    @Volatile var sSaveDateTime: String = ""
    @Volatile var sActiveSimSlotPhoneNumber = Array(2) { " " }
    @Volatile var sActiveSimSlotCountry = Array(2) { " " }
    @Volatile var iActiveSimSlot = IntArray(2) { -2 } //je daný sim slot aktivní? (dá se z něj volat?) 0 = ne, 1 = ano
    @Volatile var iActiveSimSlotESIM = IntArray(2) { 0 }
    @Volatile var iActiveSimSlotID = IntArray(2) { -2 }
    @Volatile var iActiveSimSlotIDreal = IntArray(2) { -123456789 }
    @Volatile var sActiveSimSlotID = Array(2) { "-99" } //handle_id
    @Volatile var sActiveSimSlotOperator = Array(2) { " " }
    @Volatile var sActiveSimSlotLabel = Array(2) { " " }
    @Volatile var iActiveSimSlotColor = IntArray(2) { Color.YELLOW }
    @Volatile var bActiveSimSlotSOS = Array(2) { false }
    @Volatile var handleActiveSimSlot = arrayOfNulls<PhoneAccountHandle>(2)
    @Volatile var areMultipleSIMsAvailable : Boolean = false
    @Volatile var bOnlyOneSimAvailable: Boolean = true
    @Volatile var bitmapAvatar: Bitmap? = null
    @Volatile var listPhoneNumber: List<PhoneNumber>? = null

    val SIM_LABEL_REGEX = """^(.*?)\s*\((.*?)\)\s*$""".toRegex()
    private val DIACRITICS_REMOVAL = "\\p{M}+".toRegex()
    private val NON_LETTER_NUMBER_SPACE = "[^\\p{L}\\p{N}\\s]".toRegex()


    fun resetVars() {
        bShowDialog = false
        bisUnknown = false
        sSaveNumber = ""
        sSaveFormattedNumber = ""
        sSaveName = ""
        iSaveSim = -99
        iSaveSimRecentBase = -1
        sSaveNumberType  = "" //mobil, work...
        sSaveCallType = ""  //"příchozí / odchozí ...
        sSaveDateTime = ""
        bitmapAvatar = null
        listPhoneNumber = null
        bNameIsContact = false
    }


    //vrátí počet SIM v telefonu jako int,
    // a první dva sloty předvyplní do globálních proměnných, aby byly k dispozici stále
    fun numberOfReadySim(activity: BaseSimpleActivity): Int {

        // reset (stejné hodnoty, jen stručně)
        for (i in 0..1) {
            iActiveSimSlotID[i] = -99
            iActiveSimSlotIDreal[i] = -123456789
            sActiveSimSlotID[i] = "-99"
            iActiveSimSlot[i] = -99
            sActiveSimSlotLabel[i] = ""
            sActiveSimSlotOperator[i] = ""
            sActiveSimSlotCountry[i] = ""
            iActiveSimSlotESIM[i] = 0
            sActiveSimSlotPhoneNumber[i] = ""
            iActiveSimSlotColor[i] = activity.getProperTextColor()
            handleActiveSimSlot[i] = null
            bActiveSimSlotSOS[i] = false
        }

        areMultipleSIMsAvailable = activity.areMultipleSIMsAvailable()

        var count = 0

        activity.getAvailableSIMCardLabels()
            .sortedBy { it.indexid }
            .take(2)
            .forEachIndexed { index, simAccount ->
            if (index < 2) {
                val match = SIM_LABEL_REGEX.find(simAccount.label)
                sActiveSimSlotOperator[index] = match?.groups?.get(1)?.value ?: simAccount.label
                sActiveSimSlotLabel[index] = match?.groups?.get(2)?.value ?: ""
                iActiveSimSlot[index] = 1
                iActiveSimSlotIDreal[index] = simAccount.subscriptionId
                iActiveSimSlotID[index] = simAccount.indexid   // může nabýt pouze hodnot 1 a 2 !!! viz. getAvailableSIMCardLabels
                sActiveSimSlotID[index] = simAccount.handle.id
                iActiveSimSlotColor[index] = simAccount.color
                handleActiveSimSlot[index] = simAccount.handle
                sActiveSimSlotPhoneNumber[index] = simAccount.phoneNumber
                iActiveSimSlotESIM[index] = simAccount.type //pokud je 1 jde o esimku
                bActiveSimSlotSOS[index] = isEmergencyOnlyLabel(sActiveSimSlotOperator[index])
                sActiveSimSlotCountry[index] = if (simAccount.countryISO.isBlank()) activity.getCallRegion(simAccount.handle) else simAccount.countryISO.uppercase()
                bSimAccountsChecked = true
            }
            count++
        }

        bOnlyOneSimAvailable = count == 1
        return count
    }


    fun showMyAlertDialog(
        context: Context,
        sMyText: String,
        sMyTitle: String,
        bShowTitle: Boolean,
        iButtonText: Int,
        onOk: (() -> Unit)? = null
    ) {
        val sButtontext = when (iButtonText) {
            0 -> context.getString(R.string.dialog_ok)
            else -> context.getString(R.string.dialog_close)
        }

        val builder = AlertDialog.Builder(context)
            .setMessage(sMyText)
            .setPositiveButton(sButtontext) { dialog, _ ->
                dialog.dismiss()
                onOk?.invoke()
            }
        if (bShowTitle) builder.setTitle(sMyTitle)

        val dialog = builder.create()
        dialog.show()
        context.styleDialogButtons(dialog)   // barva + tučnost tlačítek podle motivu
    }

    //zde pokud v iSimLastOutgoingCall bude 1 nebo 2 jde o funkcionalitu "volej poslední volané číslo z dialeru" a jde o číslo SIM
    fun mtsSwhoDetailDialer(activity: BaseSimpleActivity, sDialText: String, bForceDialog: Boolean, iSimLastOutgoingCall: Int, onDismiss: (() -> Unit)? = null) {

        resetVars()

        sSaveNumber = normalizeDigitsOnly(sDialText)
        sSaveFormattedNumber = sDialText
        sSaveName = sDialText

        var fakeRecentCall = RecentCall(
        id = 0,
        phoneNumber = sSaveNumber,
        normalizedPhoneNumber = "",
        region = "",
        name = sDialText,
        photoUri = "",
        startTS = 0L,
        duration = 0,
        type = 0,
        simID = iSimLastOutgoingCall,
        simColor = 0,
        specificNumber = "",
        specificType = "",
        isUnknownNumber = false,
        )


        sSaveNumberType = activity.getString(R.string.number_type1_mts)  //mobil, work...
        sSaveCallType = ""  //"příchozí / odchozí ...
        sSaveDateTime = ""

        mtsGlobalAll.bitmapAvatar = AvatarSource.bitmap(activity, AvatarSource.Kind.FAKE) //fakeAvatar(activity, R.drawable.fakeavatar)

        val iDefault = getDefaultSimSlotForCalls(activity)
        iSaveSim = iDefault  //-1 a 22 odstraní později setHelpTextForCall

        val simSlot = checkCustomSimMts(activity, mtsGlobalAll.sSaveNumber)
        if ((simSlot == 0) || (simSlot == 1)) {
            iSaveSim = simSlot
            bShowDialog = false
        }

        if (bForceDialog)  bShowDialog = true //long click na dialeru...
        if (iDefault != iSaveSim) bShowDialog = true //vybraný simslot není default pro volání

        if (setHelpTextForCall(activity)) bShowDialog = true  //není-li dostupná žádná sim bude po návratu iSaveSim -1
        //chce-li se vybírat (22) tak v iSaveSim bude první lepší slot anebo zase -1

        getCallContact(activity.applicationContext, null, mtsGlobalAll.sSaveNumber) {contact2 ->
            if (activity.isFinishing || activity.isDestroyed) {
                onDismiss?.invoke()
                return@getCallContact
            }
            if (contact2.id.toInt() != 0) {
                mtsGlobalAll.bNameIsContact = true
                mtsGlobalAll.sSaveName = contact2.name
                mtsGlobalAll.bitmapAvatar = getBitmapFromUri(activity, contact2.photoUri)
                    ?: AvatarSource.bitmap(activity, AvatarSource.Kind.FAKE) //fakeAvatar(activity, R.drawable.fakeavatar)
                fakeRecentCall = fakeRecentCall.copy(name = contact2.name, photoUri = contact2.photoUri)
            }

            //JDE z funkce "volej poslední odchozí hovor" a nebyl longpress pro force dialogu
            if ((!bForceDialog) &&(iSimLastOutgoingCall > 0)) //větší jak 0 značí, že se JDE z funkce "volej poslední odchozí hovor"
            {
                //naplníme "fake" recentcall a pošleme dál, abychom tady nemuselí řešit/vyhodnocovat simku recentcallu
                //barva sim není potřeba, bere se z uložených jednou načtených hodnot numberOfReadySim()
                //fakeRecentCall = fakeRecentCall.copy(simColor = mtsGlobalAll.iActiveSimSlotColor[(iSimLastOutgoingCall-1)])
                mtsCallRecentCall(activity,fakeRecentCall,-2, false, activity.getString(R.string.number_type6_mts))
                //onDismiss?.invoke()
                return@getCallContact
            }

            //1. vstupní bod - volání přes dialer ručně vyťukáním čísla anebo URI intentem předaným jinou aplikací
            if (bShowDialog) mtsCallShowDialog(activity, true, true, null, null, null, onDismiss = { onDismiss?.invoke() })
            else {
                CallHelper.callNumber(activity, mtsGlobalAll.sSaveNumber, mtsGlobalAll.sSaveName, mtsGlobalAll.iSaveSim)
                onDismiss?.invoke()
            }
        }


    }

    fun showNumberPickerDialog(activity: BaseSimpleActivity, selContact: cz.mts.base.models.contacts.Contact, bUseSimOne: Boolean) {
        val iSimSlot : Int = when (bUseSimOne) {
            true -> 0
            else -> 1
        }
        showNumberPickerDialog(activity, selContact, iSimSlot)
    }

    //volání recent přes ... menu (sim natvrdo vybrána uživatelem předem)
    fun mtsCallRecentCall(activity: BaseSimpleActivity, recentCall: RecentCall, bUseSimOne: Boolean) {
        val iSimSlot : Int = when (bUseSimOne) {
            true -> 0
            else -> 1
        }
        mtsCallRecentCall(activity, recentCall, iSimSlot, true)
    }

    //iSim = -2  měla by být dostupná pouze jedna SIM přes kterou se bude volat, resp. chceme systémovou sim default pro volání
    //iSim = 0, SIM 1
    //iSim = 1, SIM 2
    fun mtsCallRecentCall(activity: BaseSimpleActivity, recentCall: RecentCall?, iSim: Int, bForce: Boolean, sTypCisla: String = "") {

        if (recentCall == null) return

        //skrytému číslu nelze volat zpět
        if (recentCall.isUnknownNumber) return

        resetVars()

        //naplň proměnné
        val contact = getRecentCallValues(activity, recentCall)
        var iSimFromRecent = mtsGlobalAll.iSaveSim

        val iDefault = getDefaultSimSlotForCalls(activity)
        //sim přes kterou recent hovor probíhal tak už neexistuje
        if (iSimFromRecent < 0) iSimFromRecent = iDefault

        val simSlot = checkCustomSimMts(activity, mtsGlobalAll.sSaveNumber)
        val bForceSim = (iSim in 0..1)
        val bCustomSim = (simSlot in 0..1)
        mtsGlobalAll.iSaveSim = when {
            bForceSim -> iSim
            bCustomSim -> simSlot
            else -> iSimFromRecent // beze změny
        }
        // pro přepínání čísel v dialogu (stejná logika jako u kontaktů)
        iSaveSimIfForced = if (bForceSim) iSim else 22
        iSaveSimRecentBase = iSimFromRecent

        bShowDialog =
            (iDefault !in 0..1) ||
                (
                    (bForceSim && bCustomSim && setOf(iSaveSim, iSimFromRecent, iDefault, simSlot, iSim).size != 1) ||
                        (bForceSim && !bCustomSim && setOf(iSaveSim, iSimFromRecent, iDefault, iSim).size != 1) ||
                        (!bForceSim && bCustomSim && setOf(iSaveSim, iSimFromRecent, iDefault, simSlot).size != 1) ||
                        (!bForceSim && !bCustomSim && setOf(iSaveSim, iSimFromRecent, iDefault).size != 1)
                    )

        if (setHelpTextForCall(activity)) bShowDialog = true  //není-li dostupná žádná sim bude po návratu iSaveSim -1
                                                      //chce-li se vybírat (22) tak v iSaveSim bude první lepší slot anebo zase -1

        if (sTypCisla.isNotBlank()) {
            sSaveNumberType = sTypCisla
        }

        //2. bod volání z recents
        //sTypCisla není prázdné = "volej poslední číslo z dialeru" (fake recent), tam více čísel nechceme
        val contactForPicker = if (sTypCisla.isBlank()) contact else null
        if ((activity.config.showCallConfirmation) || (bShowDialog)) mtsCallShowDialog(activity, true, true, null, recentCall, contactForPicker)
        else CallHelper.callNumber(activity, mtsGlobalAll.sSaveNumber, mtsGlobalAll.sSaveName, mtsGlobalAll.iSaveSim)    }

    fun showNumberPickerDialog(
        activity: BaseSimpleActivity?,
        contact: Contact,
        iSim : Int,
        onDismiss: (() -> Unit)? = null) {

        if (activity == null) {
            onDismiss?.invoke()
            return
        }

        resetVars()

        val iDefault = getDefaultSimSlotForCalls(activity)

        listPhoneNumber = contact.phoneNumbers
            .sortedWith(compareByDescending<PhoneNumber> { it.isPrimary }
                .thenBy { it.dataId})

        //jméno je u kontaktů o řádek v mtsGlobalAll.sSaveNumber jen proto aby se to dalo v dialogu níže a nebyla tam mezera...
        mtsGlobalAll.sSaveName = contact.getNameToDisplay()
        mtsGlobalAll.bNameIsContact = true
        mtsGlobalAll.sSaveNumberType = " " //mobil, work...
        mtsGlobalAll.sSaveNumber = " "
        mtsGlobalAll.sSaveFormattedNumber= " "
        mtsGlobalAll.sSaveNumberType = " "

        mtsGlobalAll.bitmapAvatar = getBitmapFromUri(activity, contact.photoUri)
            ?: AvatarSource.bitmap(activity, AvatarSource.Kind.FAKE) //fakeAvatar(activity, R.drawable.fakeavatar)


        val count = listPhoneNumber?.size ?: 0
        //pokud je v seznamu jen jedno číslo tak ho ulož do global proměnných
        mtsGlobalAll.sSaveNumber = listPhoneNumber?.takeIf { it.size == 1 }
            ?.firstOrNull()
            ?.value //normalizedNumber
            ?: ""

        when (iDefault) {
            0 -> mtsGlobalAll.iSaveSim = 0
            1 -> mtsGlobalAll.iSaveSim = 1
            else ->   mtsGlobalAll.bShowDialog = true  //iDefault = -1 nebo 22
        }

        val simSlot = checkCustomSimMts(activity, mtsGlobalAll.sSaveNumber)
        val bForceSim = (iSim in 0..1)
        val bCustomSim = (simSlot in 0..1)
        iSaveSim = when {
            bForceSim -> iSim
            bCustomSim -> simSlot
            else -> iSaveSim // beze změny
        }

        if (!bShowDialog) {
            bShowDialog =
                (iDefault !in 0..1) ||
                    (
                        (bForceSim && bCustomSim && setOf(iSaveSim, iDefault, simSlot, iSim).size != 1) ||
                            (bForceSim && !bCustomSim && setOf(iSaveSim, iDefault, iSim).size != 1) ||
                            (!bForceSim && bCustomSim && setOf(iSaveSim, iDefault, simSlot).size != 1) ||
                            (!bForceSim && !bCustomSim && setOf(iSaveSim, iDefault).size != 1)
                        )
        }

        if (setHelpTextForCall(activity)) bShowDialog = true
        //zajímá nás pouze forced
        if (bForceSim) mtsGlobalAll.iSaveSimIfForced = mtsGlobalAll.iSaveSim
        //ostatní nás nezajímá proto podvrhneme hloupost
        else mtsGlobalAll.iSaveSimIfForced = 22

        //3. bod z kontaktů
        if ((activity.config.showCallConfirmation) || (bShowDialog) || (count > 1))  mtsCallShowDialog(activity, true, false, null, null, contact,  onDismiss = { onDismiss?.invoke() })
        else {
            CallHelper.callNumber(activity, mtsGlobalAll.sSaveNumber, mtsGlobalAll.sSaveName, mtsGlobalAll.iSaveSim)
            onDismiss?.invoke()
        }
    }

  fun mtsCallShowDialog(
      activity: BaseSimpleActivity,
      bDoCall: Boolean,  //false = zobrazení detailu hovoru
      bDialogShowInfoOnly: Boolean, //true jde o volání z recent hovorů; false jdeme z kontaktů
      viewX: View? = null, //pokud není null, jde se z ShowGroupedCallsDialog (nechceme volat, ale jen ukázat detaily hovoru)
      recent : RecentCall? = null,  //čte se jen pokud bDoCall == false
      contact : Contact? = null,
      onDismiss: (() -> Unit)? = null) {

      val iAvailableSimCount = numberOfReadySim(activity) //aby se vyplnily globální proměnné
      val bShakeOn = activity.config.shakeEffectConfirmingCall
      val bEvasControlMode = (iAvailableSimCount > 1) && (!bShakeOn)
      val formatPhoneNumbers = activity.config.formatPhoneNumbers
//        val iProperBackgroundColor = activity.getProperBackgroundColor()
      val iProperPrimaryColor = activity.getProperPrimaryColor()
      val iProperTextColor = activity.getProperTextColor()
      val iProperTextColorSecondary = iProperTextColor.adjustAlpha(0.4f)

      try {(viewX?.parent as? ViewGroup)?.removeView(viewX) //pokud je viewX už někde připojený tak se odpojí dřív, než ho předáme dialogu
      } catch (_: Exception) { }

      val view = if (viewX == null) LayoutInflater.from(activity).inflate(R.layout.dialog_do_call, null)
      else viewX
      val spamrating = view.findViewById<TextView>(R.id.spamRate)
      val country = view.findViewById<TextView>(R.id.country)
      country.setTextColor(iProperTextColor)
      val photo = view.findViewById<ImageView>(R.id.photo)
      val phoneNumber = view.findViewById<TextView>(R.id.phoneNumber)
      phoneNumber.setTextColor(iProperTextColor)
      val specificType = view.findViewById<TextView>(R.id.specificType)
      specificType.setTextColor(iProperPrimaryColor)
      // tučnost typu čísla podle stejného nastavení jako tlačítka dialogů
      specificType.setTypeface(specificType.typeface, if (activity.config.boldDialogButtons) Typeface.BOLD else Typeface.NORMAL)
      val name = view.findViewById<TextView>(R.id.name)
      name.setTextColor(iProperTextColor)
      val simInfo = view.findViewById<TextView>(R.id.sim1Info)
      simInfo.setTextColor(iProperTextColor)
      val sim2Info = view.findViewById<TextView>(R.id.sim2Info)
      sim2Info.setTextColor(iProperTextColor)
      val simIcon = view.findViewById<ImageView>(R.id.sim1Icon)
      val simIconTwo = view.findViewById<ImageView>(R.id.sim2Icon)
      val simIconCustom = view.findViewById<ImageView>(R.id.simIconCustom)
      val pinSaveSim = view.findViewById<TextView>(R.id.pinIcon)
      pinSaveSim.setTextColor(iProperTextColor)
      val spacerBeforeSim1 = view.findViewById<View>(R.id.spacerBeforeSim1)
      simIcon.visibility = View.VISIBLE
      specificType.visibility = View.VISIBLE
      spamrating.visibility = View.GONE
      var e164phoneNumber = ""
      var handleOfRecent: PhoneAccountHandle? = null
      var contactRecent: Contact? = null
      var nameRecent = ""

      val iAccentColor = iProperTextColor

      var bOnlyOne = false

      val recentNumber = mtsGlobalAll.sSaveNumber
      // recent uloženého kontaktu s víc čísly -> všechna čísla jako u kontaktů
      val recentNumbers: List<PhoneNumber>? =
          if (bDialogShowInfoOnly && bDoCall && !bisUnknown && contact != null && contact.phoneNumbers.size > 1)
              contact.phoneNumbers.sortedWith(compareByDescending<PhoneNumber> { it.isPrimary }.thenBy { it.dataId })
          else null
      val bRecentPicker = recentNumbers != null
      val numbersForList: List<PhoneNumber>? = if (bRecentPicker) recentNumbers else listPhoneNumber

      // u kontaktů musíme vyplnit správné čísla pro výběr pokud jich je více
      if (!bDialogShowInfoOnly || bRecentPicker) {
          val contactsRegion = activity.appLocaleCountry()  //getCallRegion()  // země SIM, jinak jazyk aplikace

          val phoneListContainer = LinearLayout(activity).apply {
              orientation = LinearLayout.VERTICAL
              setPadding(0, 8, 0, 8)
          }

          // Triple = (surové číslo z kontaktu, formátované pro zobrazení, typ čísla)
          val phoneList = numbersForList
              ?.filterNotNull()
              ?.map {
                  Triple(
                      it.value,
                      numberForRecents(it.value, formatPhoneNumbers, contactsRegion),
                      activity.getPhoneNumberTypeText(it.type, it.label).lowercase()
                  )
              } ?: emptyList()

          // předvybrané číslo: u recentu to, ze kterého hovor je; u kontaktů první
          val selectedIndex = if (bRecentPicker)
              phoneList.indexOfFirst { areSamePhoneNumber(it.first, recentNumber) }.coerceAtLeast(0)
          else 0

          //toto se u kontaktů již nepoužívá, ale ponechám zde
          mtsGlobalAll.sSaveFormattedNumber = phoneList.joinToString("\n") { (_, formatted, label) ->
              "$formatted ($label)"
          }

          // Nastav výchozí hodnoty
          if (phoneList.isNotEmpty()) {
              mtsGlobalAll.sSaveNumber = phoneList[selectedIndex].first      // surové číslo
              mtsGlobalAll.sSaveNumberType = phoneList[selectedIndex].third  // typ
          } else {
              mtsGlobalAll.sSaveNumber = ""
              mtsGlobalAll.sSaveNumberType = ""
          }

          val showEmoji = phoneList.size > 1

          phoneList.forEachIndexed { index, (raw, formatted, label) ->
              val numberView = TextView(activity).apply {
                  text = makePhoneText(formatted, index == selectedIndex, iProperPrimaryColor, showEmoji)
                  textSize = 20f
                  setPadding(0, 12, 0, 12)
                  gravity = Gravity.START
                  setTextColor(iAccentColor)
                  setTypeface(null, if (index == selectedIndex) Typeface.BOLD else Typeface.NORMAL)
              }

              numberView.setOnClickListener {
                  // reset všech ostatních
                  for (i in 0 until phoneListContainer.childCount) {
                      val child = phoneListContainer.getChildAt(i) as TextView
                      val (_, childFormatted, _) = phoneList[i]          // bylo: val (childFormatted, _)
                      child.text = makePhoneText(childFormatted, false, iProperPrimaryColor, showEmoji)
                      child.setTypeface(null, Typeface.NORMAL)
                  }

                  // zvýrazni vybraný
                  numberView.text = makePhoneText(formatted, true, iProperPrimaryColor, showEmoji)
                  numberView.setTypeface(null, Typeface.BOLD)

                  // ulož výběr
                  mtsGlobalAll.sSaveNumber = raw
                  mtsGlobalAll.sSaveNumberType = label
                  specificType.text = label

                  //musí se překreslit i custom SIMky !!!!!!!!
                  pinSaveSim.text = "📌 "
                  val simSlot = checkCustomSimMts(activity, mtsGlobalAll.sSaveNumber)
                  val bForceSim = (iSaveSimIfForced in 0..1)
                  val bCustomSim = (simSlot in 0..1)

                  iSaveSim = when {
                      bForceSim -> iSaveSimIfForced
                      bCustomSim -> simSlot
                      bRecentPicker && iSaveSimRecentBase in 0..1 -> iSaveSimRecentBase   // SIM původního recentu
                      else -> getDefaultSimSlotForCalls(activity) //může vrátit 22 i -1
                  }

                  if (bCustomSim) {
                      drawSim(simIconCustom, null,  simSlot, iProperTextColor, false)
                      if (areMultipleSIMsAvailable) simIconCustom.visibility = View.VISIBLE
                  } else simIconCustom.visibility = View.GONE

                  setHelpTextForCall(activity)
                  //if (iSaveSim == 22) iSaveSim = iActiveSimSlot.indexOf(1) //to udělá i setHelpTextForCall

                  if (bEvasControlMode) {
                      //pouze změnit font podle iSaveSim čím zvýrazníme default sim, přes kterou by se mělo volat
                      if (iSaveSim <= 0) {
                          simInfo.setTextColor(iProperTextColor)
                          sim2Info.setTextColor(iProperTextColorSecondary)
                      } else {
                          simInfo.setTextColor(iProperTextColorSecondary)
                          sim2Info.setTextColor(iProperTextColor)
                      }
                  } else {
                      drawSim(simIcon, simInfo, mtsGlobalAll.iSaveSim, iProperTextColor, true)
                  }
              }

              phoneListContainer.post {
                  if (!bOnlyOne) {
                      phoneListContainer.getChildAt(selectedIndex)?.performClick()
                      bOnlyOne = true
                  }
              }

              phoneListContainer.addView(numberView)
          }

          // nahradíme původní TextView kontejnerem
          val parent = phoneNumber.parent as ViewGroup
          val index = parent.indexOfChild(phoneNumber)
          parent.removeView(phoneNumber)
          parent.addView(phoneListContainer, index)
      } else { //jdeme zde z recents
          phoneNumber.text = mtsGlobalAll.sSaveFormattedNumber
          phoneNumber.setTypeface(null, Typeface.BOLD)
      }


      name.text = mtsGlobalAll.sSaveName
      //10 kliknutí zapne DEBUG mód, ve kterém se nebude volat, ale ukazovat jen dialog s infem
      var clickCount = 0
      var lastClickTime = 0L
      name.setOnClickListener {
          val currentTime = System.currentTimeMillis()
          // Pokud mezi kliknutími uplyne víc než 1,5 sekundy → resetuj čítač
          if (currentTime - lastClickTime > 1500) {
              clickCount = 0
          }
          clickCount++
          lastClickTime = currentTime
          if (clickCount >= 10) {
              clickCount = 0 // reset po splnění
              if (mtsGlobalAll.sSaveName.lowercase().indexOf("karel") > -1) {
                  activity.config.apply {
                      themeIdSaved = 9
                      textColor = Color.parseColor("#000000")
                      backgroundColor = Color.parseColor("#FED900")
                      primaryColor = Color.parseColor("#106D1F")
                      accentColor = Color.parseColor("#106D1F")
                      navBarColor = Color.parseColor("#106D1F")
                  }
                  iSaveDebugMode = 2
                  Toast.makeText(activity, "Debug mode \uD83C\uDF35Karel :)$iSaveDebugMode", Toast.LENGTH_SHORT).show()
                  activity.config.easterEggMode = true
                  activity.finish()
              }
          }
      }


      specificType.text = mtsGlobalAll.sSaveNumberType
      sim2Info.setTypeface(null, Typeface.NORMAL)
      if (bDoCall) {
          country.text = ""
          country.visibility = View.GONE

          if (bEvasControlMode) {  //nechceme animaci a máme více símek
              simIconTwo.visibility = View.VISIBLE
              spacerBeforeSim1.visibility = View.VISIBLE
              val areOperatorSame = sActiveSimSlotOperator[0] == sActiveSimSlotOperator[1]
              setHelpTextForCall(activity, 0, areOperatorSame)
              drawSim(simIcon, simInfo,  0, iProperTextColor, true)
              setHelpTextForCall(activity, 1, areOperatorSame)
              drawSim(simIconTwo, sim2Info,  1, iProperTextColor, true)
              if (iSaveSim <= 0) {
                  simInfo.setTextColor(iProperTextColor)
                  sim2Info.setTextColor(iProperTextColorSecondary)
              } else {
                  simInfo.setTextColor(iProperTextColorSecondary)
                  sim2Info.setTextColor(iProperTextColor)
              }
          } else {
              drawSim(simIcon, simInfo,  mtsGlobalAll.iSaveSim,iProperTextColor, true)
              simIconTwo.visibility = View.GONE
              val callNowText = activity.config.callNowMtsText
              sim2Info.text = if (callNowText.isNotBlank() && bShakeOn) "\n   " + callNowText.replace("\n", "   \n   ") + "\n   "
              else if (callNowText.isNotBlank() && !bShakeOn) callNowText
              else if (bShakeOn) "\n   " + activity.getString(R.string.call_now_mts_a) + "   \n   " + activity.getString(R.string.call_now_mts_b) + "   \n   \u260E\n     "
              else activity.getString(R.string.call_now_mts_a) + " " + activity.getString(R.string.call_now_mts_b) + " \u260E "
              sim2Info.setTypeface(null, Typeface.BOLD)
              sim2Info.setTextColor(specificType.textColors)
              if (bShakeOn) sim2Info.startAnimation(AnimationUtils.loadAnimation(activity, R.anim.shake_pulse_animation))
          }
      } else { //info o hovoru (nechceme volat)
          simIcon.visibility = View.GONE
          simIconTwo.visibility = View.GONE
          sim2Info.text = ""
          country.visibility = View.VISIBLE

          val isRecentNull = recent == null
          val rawNumber = if (isRecentNull) normalizeDigitsOnly(mtsGlobalAll.sSaveNumber)
          else normalizeDigitsOnly(recent.normalizedPhoneNumber.ifBlank { recent.phoneNumber })

          val rawCountry = if (!isRecentNull) recentsRegion(recent.region, recent.simID, activity.appLocaleCountry())
          else normalizeRegionOrNull(sActiveSimSlotCountry.getOrNull(iSaveSim)) ?: activity.appLocaleCountry()

          //val rawCountry = if (!isRecentNull && recent.region.isNotBlank()) recent.region
          //                 else if (mtsGlobalAll.iSaveSim == 0) mtsGlobalAll.sActiveSimSlotCountry[0]
          //                 else if (mtsGlobalAll.iSaveSim == 1) mtsGlobalAll.sActiveSimSlotCountry[1]
          //                 else activity.appLocaleCountry()

          country.text = getCountryAndDescriptionWithFlag(rawNumber, rawCountry, activity.appLocale())
          drawSim(simIcon, simInfo,  mtsGlobalAll.iSaveSim,iProperTextColor, false)

          contactRecent = if (!isRecentNull) CacheContacts.findContactByCall(recent)
          else null

          nameRecent = if (!isRecentNull) recent.name
          else " "

          //neuložené číslo, nevyskytující se v kontaktech
          if (mtsGlobalAll.sSaveNumberType == activity.getString(R.string.number_type2_mts)) {
              spamrating.visibility = View.VISIBLE
              spamrating.text = "∴" //signál, že se zde testuje na spam
              spamrating.setTextColor(iProperPrimaryColor)
              e164phoneNumber = toE164OrNull(rawNumber, rawCountry, activity.appLocaleCountry()) ?: ""
              handleOfRecent = if (mtsGlobalAll.iSaveSim in 0..1) handleActiveSimSlot[mtsGlobalAll.iSaveSim] else null
              getCallFilterInfo(activity.applicationContext, rawNumber, e164phoneNumber, rawCountry) { result ->
                  if (result != null) {
                      val sSpamPin = checkNumberForRating(result, mtsGlobalAll.sSaveNumber, true)
                      if (spamrating.isAttachedToWindow) {
                          if (sSpamPin.text.isNotBlank()) spamrating.text = sSpamPin.text
                          if (sSpamPin.isSpam) specificType.text = activity.getString(R.string.is_spam_call).lowercase(activity.appLocale())
                          spamrating.setOnClickListener {
                              if (sSpamPin.spamCheckSource == -999) activity.toast(result.error, Toast.LENGTH_LONG)
                              else if (spamrating.text == "∴") activity.toast("Spamcheck is enabled")
                              else FakeActivity.start(activity, mtsGlobalAll.sSaveNumber, sSpamPin.spamCheckSource)
                          }
                      }
                  }
              }
          }
      }


      name.setTypeface(null, if (bNameIsContact || bisUnknown) Typeface.BOLD else Typeface.NORMAL)

      val titleView = TextView(activity).apply {
          text = " "
          setTextColor(iAccentColor)
          //    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
          gravity = Gravity.LEFT
          //    setPadding(0, 40, 0, 20)  // uprav padding, aby byl symetrický
          //setTypeface(null, Typeface.BOLD)
          //setPadding(52, 49, 0, 20)
      }

      val thirdDisabled = activity.config.disableThirdDialogButton

      val dialog = AlertDialog.Builder(activity)
          //   .setCustomTitle(titleView) //title nepoužíváme dělá nám jen mezeru
          .setView(view)
          .setPositiveButton(if (bDoCall) R.string.dialog_back else R.string.dialog_close) { _, _ -> resetVars() }
          .setNeutralButton(R.string.dialog_sms) { _, _ -> sendSMS(activity, mtsGlobalAll.sSaveNumber) }
          .apply {
              when {
                  !bDoCall && !thirdDisabled ->
                      setNegativeButton(R.string.dialog_call) { _, _ -> mtsCallRecentCall(activity, recent, -2, false) }
                  else ->
                      setNegativeButton("⧉  ") { _, _ -> activity.copyToClipboard(mtsGlobalAll.sSaveNumber) }
              }
          }
          .create()

      dialog.show()
      activity.styleDialog(dialog)

      val negativeButton = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
      val neutralButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)

      if (bisUnknown) {
          neutralButton?.visibility = View.GONE  // SMS
          negativeButton?.visibility = View.GONE // Call
      }

      //předání infa
      var dismissed = false
      dialog.setOnDismissListener {
          if (dismissed) return@setOnDismissListener
          dismissed = true
          onDismiss?.invoke()
      }

      if (areMultipleSIMsAvailable) {
          pinSaveSim.visibility = View.VISIBLE
          pinSaveSim.text = "📌 "
          val simSlot = checkCustomSimMts(activity, mtsGlobalAll.sSaveNumber)
          if ((simSlot == 0) || (simSlot == 1)) {
              drawSim(simIconCustom, null,  simSlot, iProperTextColor, false)
              simIconCustom.visibility = View.VISIBLE
          } else {
              simIconCustom.visibility = View.GONE
          }

          pinSaveSim.setOnClickListener {
              val simSlot = checkCustomSimMts(activity, mtsGlobalAll.sSaveNumber)
              var visibility = false
              //zatím není nic přiřazeno
              if (simSlot == -4) {
                  if (iAvailableSimCount > 0 && (iSaveSim in 0..1)) {
                      saveCustomSimMts(activity, mtsGlobalAll.sSaveNumber, mtsGlobalAll.iSaveSim)
                      visibility = true
                  }
              } else {
                  removeCustomSimMts(activity, mtsGlobalAll.sSaveNumber)
                  visibility = false
              }
              drawSim(simIconCustom, null,  mtsGlobalAll.iSaveSim, iProperTextColor, false)
              simIconCustom.visibility = if (visibility) View.VISIBLE else View.GONE
          }
      } //if (areMultipleSIMsAvailable)
      else pinSaveSim.visibility = View.GONE //pouze jedna sim, takže špendlík schováme

      //pokud nezobrazujeme detail hovoru ale chceme volat (je jedno jestli z recent nebo kontaktů)
      //pak umožníme přepínat SIMku, ale jen tehdy jsou-li dostupné
      if (bDoCall) {
          simInfo.setOnClickListener {
              if (bEvasControlMode) {
                  // klik znamená volání z SIM1 a né přepínání SIMek
                  dialog.dismiss()
                  CallHelper.callNumber(activity, mtsGlobalAll.sSaveNumber, mtsGlobalAll.sSaveName, 0)
              }
              else if ((bDoCall) && (iActiveSimSlot[0] == 1) && (iActiveSimSlot[1] == 1)) {
                  if (mtsGlobalAll.iSaveSim == 0) mtsGlobalAll.iSaveSim = 1
                  else mtsGlobalAll.iSaveSim = 0
                  setHelpTextForCall(activity)
                  drawSim(simIcon, simInfo,  mtsGlobalAll.iSaveSim, iProperTextColor, true)
              }
          }
      }
      else {
          simInfo.setOnClickListener {
              // if (e164phoneNumber.isNotBlank()) {
              val mainActivity = activity as? MainActivity
              if (mainActivity != null) {
                  dialog.dismiss()
                  if (contactRecent != null) mainActivity.showContactCallHistory(contactRecent.getNameToDisplay(), contactRecent.photoUri, 2, handleOfRecent, contactRecent, recent) //známý kontakt
                  else if (bisUnknown) mainActivity.showContactCallHistory(nameRecent, null, 1, handleOfRecent, null, recent) //skryté volání
                  else mainActivity.showContactCallHistory(e164phoneNumber, null, 0, handleOfRecent, null, recent)
              }
              // }
          }
      }

      simIcon.setOnClickListener {
          if (bEvasControlMode) {
              //pokud je nějaká SIM uložena tak ji odstraníme bez toastu a pinSaveSim.performClick() se postará o uložení a překreslení nové
              if (checkCustomSimMts(activity, mtsGlobalAll.sSaveNumber) != -4)
                  removeCustomSimMts(activity, mtsGlobalAll.sSaveNumber, false)
              iSaveSim = 0
              pinSaveSim.performClick()
          }
          else simInfo.performClick()
      }

      if (bDoCall) {
          sim2Info.setOnClickListener {
              if (bEvasControlMode) {
                  // klik znamená volání z druhé simky v bEvasControlMode
                  dialog.dismiss()
                  CallHelper.callNumber(activity, mtsGlobalAll.sSaveNumber, mtsGlobalAll.sSaveName, 1)
              } else {
                  dialog.dismiss()
                  //pokud není žádná aktivní SIM tak pouze zde je v iSaveSim -1
                  CallHelper.callNumber(activity, mtsGlobalAll.sSaveNumber, mtsGlobalAll.sSaveName, mtsGlobalAll.iSaveSim)
              }
          }
      }

      simIconTwo.setOnClickListener {
          if (bEvasControlMode) {
              //pokud je nějaká SIM uložena tak ji odstraníme bez toastu a pinSaveSim.performClick() se postará o uložení a překreslení nové
              if (checkCustomSimMts(activity, mtsGlobalAll.sSaveNumber) != -4)
                  removeCustomSimMts(activity, mtsGlobalAll.sSaveNumber, false)
              iSaveSim = 1
              pinSaveSim.performClick()
          }
          else sim2Info.performClick()
      }

      if (bisUnknown) {
          name.setTextColor(iProperPrimaryColor)
          simIconCustom.visibility = View.GONE
          country.visibility = View.GONE
          pinSaveSim.visibility = View.GONE
          specificType.visibility = View.GONE
          mtsGlobalAll.bitmapAvatar = fakeAvatar(activity, R.drawable.anonymousavatar)
          mtsGlobalAll.sSaveNumber = ""
      }

      //obrázek a akce na něm
      mtsGlobalAll.bitmapAvatar?.let { avatar -> photo.setImageBitmap(SimpleContactsHelper(activity.baseContext).getCircularBitmap(avatar)) }
      photo.setOnClickListener {
          getCallContact(activity.applicationContext, null, normalizeDigitsOnly(mtsGlobalAll.sSaveNumber)) { contact ->
              if (contact.id.toInt() != 0) {
                  dialog.dismiss()
                  resetVars()
                  if (activity.isFinishing || activity.isDestroyed) resetVars()
                  else activity.startContactDetailsIntentID(contact.id, contact.source)
              }
          }
      }

  }

    fun fakeAvatar(context: Context, drawableResId: Int): Bitmap {
        // Načtení drawable jako bitmapa
        val drawable = ContextCompat.getDrawable(context, drawableResId) ?: return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val bitmap = Bitmap.createBitmap(drawable.intrinsicWidth, drawable.intrinsicHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }

    fun getBitmapFromUri(context: Context, uriString: String?): Bitmap? {
        if (uriString.isNullOrBlank()) return null

        return runCatching {
            val uri = Uri.parse(uriString)
            context.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input)
            }
        }.getOrNull()
    }


    fun sendSMS(activity: BaseSimpleActivity, sNumber: String) {
        resetVars()
        if (sNumber.isNotBlank()) activity.launchSendSMSIntent( normalizeDigitsOnly(sNumber))
    }


  //  Hodnota	Význam
  //  0	Výchozí SIM1
  //  1	Výchozí SIM2
  //  22	Zeptej se dialogem
  //  -1	Žádná aktivní SIM, volání není možné

  //vrací index (viz. getAvailableSIMCardLabels)  který je výchozí pro volání

    fun getDefaultSimSlotForCalls(activity: BaseSimpleActivity): Int {

        val iSimActiveCount = numberOfReadySim(activity)
        if (iSimActiveCount <= 0) return -1  //žádná SIM
        else if (iSimActiveCount == 1) return iActiveSimSlot.indexOf(1) //jen jedna SIM

        val defaultHandle : PhoneAccountHandle? = try {
            activity.telecomManager2.getDefaultOutgoingPhoneAccount(PhoneAccount.SCHEME_TEL)
        } catch (_ : SecurityException) {
            null
        }

        //máme více SIM v telefonu
        try {

            if (defaultHandle != null) {
                val defaultPhoneAccountID = defaultHandle.id
                if (iActiveSimSlot[0] == 1 && defaultPhoneAccountID.equals(sActiveSimSlotID[0])) return 0
                if (iActiveSimSlot[1] == 1 && defaultPhoneAccountID.equals(sActiveSimSlotID[1])) return 1
            }

            val defaultVoiceSubId = SubscriptionManager.getDefaultVoiceSubscriptionId()
            if (defaultVoiceSubId < 0) return 22 //neplatná hodnota, anebo si uživatzel chce ručně vybírat

          //  if (iActiveSimSlot[0] == 1 && iActiveSimSlotIDreal[0] == defaultVoiceSubId) return 0
          //  if (iActiveSimSlot[1] == 1 && iActiveSimSlotIDreal[1] == defaultVoiceSubId) return 1

            if (iActiveSimSlot[0] == 1 && sActiveSimSlotID[0] == defaultVoiceSubId.toString()) return 0
            if (iActiveSimSlot[1] == 1 && sActiveSimSlotID[1] == defaultVoiceSubId.toString()) return 1

        } catch (_: Exception) {
        }
            return 22
    }

    fun getRecentCallValues(activity: BaseSimpleActivity, recentCall: RecentCall) : Contact? {

        if (!bSimAccountsChecked) numberOfReadySim(activity)
        var contact : Contact? = null

        bisUnknown = recentCall.isUnknownNumber

        // ---- číslo, na které se volalo ----
        mtsGlobalAll.sSaveNumber = when {
            bisUnknown -> activity.getString(R.string.number_type5_mts) //skryté číslo
            else -> recentCall.specificNumber.ifBlank { recentCall.phoneNumber }

        }

        val region = recentsRegion(recentCall.region, recentCall.simID, activity.appLocaleCountry())
        // formátované číslo mezerami pokud je formátování ON v settings...
        mtsGlobalAll.sSaveFormattedNumber = if (bisUnknown) activity.getString(R.string.unknown)
                                            else numberForRecents(mtsGlobalAll.sSaveNumber, activity.config.formatPhoneNumbers, region)

       // val rawCountry = if (recentCall.region.isNotBlank()) recentCall.region
       // else if (recentCall.simID == 1) mtsGlobalAll.sActiveSimSlotCountry[0]
       // else if (recentCall.simID == 2) mtsGlobalAll.sActiveSimSlotCountry[1]
       // else activity.appLocaleCountry()
        // formátované číslo mezerami pokud je formátování ON v settings...
        //mtsGlobalAll.sSaveFormattedNumber = if (bisUnknown) {activity.getString(R.string.unknown) }
       //                                     else { numberForRecents(mtsGlobalAll.sSaveNumber,  activity.config.formatPhoneNumbers, rawCountry)  }

        if (!bisUnknown && mtsGlobalAll.sSaveNumber.isNotBlank())
            contact = CacheContacts.findContactByPhoneNumber(mtsGlobalAll.sSaveNumber)

        var typeLabel = recentCall.specificType // typ čísla (mobil, práce...), vyplněný jen u kontaktů s víc čísly
        var isSingleNumberContact = false
        if (typeLabel.isBlank() && !bisUnknown && mtsGlobalAll.sSaveNumber.isNotBlank()) {
            isSingleNumberContact = contact != null && contact.phoneNumbers.size == 1
            if (!isSingleNumberContact) {
                typeLabel = activity.resolveSpecificPhone(contact, mtsGlobalAll.sSaveNumber)
            }
        }

        //může být -1  pokud už není vložena simka, přes kterou hovor probíhal!!!
        //recentCall.simID může být:
        //-1 hovor probíhal přes sim, která už není vložena
        // 1 probíhal přes SIM1
        // 2 probíhal přes SIM2
        mtsGlobalAll.iSaveSim = iActiveSimSlotID.indexOf(recentCall.simID)
        //iSaveSim tedy bude -1, 0, 1

        //jméno
        mtsGlobalAll.sSaveName = when {
            bisUnknown -> mtsGlobalAll.sSaveNumber //skryté číslo
            recentCall.name.isNotBlank() -> recentCall.name
            else -> mtsGlobalAll.sSaveFormattedNumber
        }

        // pozor, číslo bez kontaktu: jméno je jen číslo (nebo prázdné); porovnává se se SUROVÝM číslem,
        // protože formátování s 00 / 011 mění číslice !!!
        val nameDigits = normalizeDigitsOnly(recentCall.name)
        val isNoContact = !bisUnknown && (recentCall.name.isBlank() ||
            (nameDigits.isNotBlank() && nameDigits == normalizeDigitsOnly(mtsGlobalAll.sSaveNumber)))
        mtsGlobalAll.bNameIsContact = !bisUnknown && !isNoContact

        mtsGlobalAll.sSaveNumberType = when {
            bisUnknown -> "" //skryté číslo
            isNoContact -> activity.getString(R.string.number_type2_mts) //číslo bez kontaktu
            isSingleNumberContact -> activity.getString(R.string.number_type4_mts) //jediné číslo u kontaktu
            typeLabel.isNotEmpty() -> typeLabel.lowercase() //kontakt s víc čísly: mobil, práce...
            else -> "" //víc čísel, ale typ je prázdný (vlastní typ bez názvu)
        }

        //typ hovoru
        mtsGlobalAll.sSaveCallType = when (recentCall.type) {
            1, 9 -> activity.getString(R.string.call_type1_mts)
            2, 10 -> activity.getString(R.string.call_type2_mts)
            3 -> activity.getString(R.string.call_type3_mts)
            4 -> activity.getString(R.string.call_type4_mts)
            5 -> activity.getString(R.string.call_type5_mts)
            6 -> activity.getString(R.string.call_type6_mts)
            7 -> activity.getString(R.string.call_type7_mts)
            else -> activity.getString(R.string.call_type8_mts) + " (" + recentCall.type + ")"
        }

        val ts = if (recentCall.startTS < 10_000_000_000L) {
            recentCall.startTS * 1000
        } else {
            recentCall.startTS
        }
        mtsGlobalAll.sSaveDateTime = ts.formatDateOrTime(activity, true, true, false , true)

        mtsGlobalAll.bitmapAvatar = getBitmapFromUri(activity, recentCall.photoUri)
            ?: SimpleContactsHelper(activity).getContactLetterIcon(mtsGlobalAll.sSaveName)
            //AvatarSource.bitmap(activity, AvatarSource.Kind.FAKE) //fakeAvatar(activity, R.drawable.fakeavatar)

        return contact
    }

    fun setHelpTextForCall(activity : BaseSimpleActivity, iForceSavedSim : Int = -1, areOperatorSame : Boolean = false) : Boolean {
        mtsGlobalAll.sSaveDateTime = " "
        val iSaveSimTempX = iSaveSim
        if  (iForceSavedSim >= 0) iSaveSim = iForceSavedSim

        var bRet = false

        if (iSaveSim in 0..1) {
            mtsGlobalAll.sSaveCallType =
                if (bOnlyOneSimAvailable) activity.getString(R.string.call_from_sim_mts)
                else activity.getString(R.string.call_from_sim_mts) + (iSaveSim + 1).toString()
        }
        else if (iSaveSim == 22) {
            bRet = true
            iSaveSim = iActiveSimSlot.indexOf(1)
            mtsGlobalAll.sSaveCallType =
                if (bOnlyOneSimAvailable) activity.getString(R.string.call_from_sim_mts)
                else activity.getString(R.string.call_from_sim_mts) + (iSaveSim + 1).toString()
        }

        if (iSaveSim in 0..1) {
            mtsGlobalAll.sSaveDateTime =
                buildSimInfo(
                     mtsGlobalAll.sActiveSimSlotOperator[iSaveSim],
                     mtsGlobalAll.sActiveSimSlotLabel[iSaveSim],
                    areOperatorSame)
        }
        if (iSaveSim < 0)  {
            bRet = true
            mtsGlobalAll.sSaveCallType = activity.getString(R.string.none_sim_mts)
        }

        if (iSaveSim in 0..1) {
            if (iActiveSimSlot[iSaveSim] != 1) bRet = true  //z vybraného simslotu nelze volat
        }

        if  (iForceSavedSim >= 0) iSaveSim = iSaveSimTempX
        return bRet
    }

    fun buildSimInfo(
        operator: String,
        label: String,
        withLabel: Boolean // se posílá true jen pokud SIM1 i SIM2 mají stejný operator String
    ): String {
        return when {
            operator.isNotBlank()  && label.isNotBlank() && withLabel ->
                "$operator, $label"
            operator.isNotBlank()  ->
                "($operator)"
            label.isNotBlank() ->
                "($label)"
            else ->
                " "
        }
    }

    fun makePhoneText(
        formatted: String,
        isSelected: Boolean,
        markerColor: Int,
        showEmoji: Boolean
    ): CharSequence {

        if (!isSelected || !showEmoji) return formatted

        val sb = SpannableStringBuilder(formatted)
        val marker = "  «"  //"  ✅"
        val markerStart = sb.length
        sb.append(marker)
        sb.setSpan(ForegroundColorSpan(markerColor), markerStart, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(StyleSpan(Typeface.BOLD), markerStart, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sb
    }

    fun drawSim(imageView: ImageView, tw: TextView?, iSimSlot: Int, ifallBackColor: Int, bDoCalltype: Boolean) {

        // Vyber správnou ikonu podle SIM slotu
        val iconRes = when (iSimSlot) {
            0 -> if (bActiveSimSlotSOS[iSimSlot]) R.drawable.ic_sim_alert else R.drawable.ic_sim1
            1 -> if (bActiveSimSlotSOS[iSimSlot]) R.drawable.ic_sim_alert else R.drawable.ic_sim2
            else -> R.drawable.ic_sim_alert //např. -1 kdy jde o simku, která už není vložena, a recent hovor nemůže ukazat správnou sim
        }

        if (tw != null) {
            tw.text = if (bDoCalltype && mtsGlobalAll.sSaveDateTime.isNotBlank()) mtsGlobalAll.sSaveCallType + "\r\n" + mtsGlobalAll.sSaveDateTime
                      else if (bDoCalltype && mtsGlobalAll.sSaveDateTime.isBlank()) mtsGlobalAll.sSaveCallType
                      else mtsGlobalAll.sSaveDateTime
        }

        try {
            val drawable = AppCompatResources.getDrawable(imageView.context, iconRes)?.mutate()

            if (drawable != null) {
                val simColor = if ((iSimSlot in 0..1) && (mtsGlobalAll.iActiveSimSlotIDreal[iSimSlot] != -123456789)) (mtsGlobalAll.iActiveSimSlotColor.getOrNull(iSimSlot)) ?: ifallBackColor
                else ifallBackColor //např. sim, která už není vložena, ale hovor byl přes ní uskutečněn
                drawable.setTint(simColor)
                imageView.setImageDrawable(drawable)
            }
        } catch (_: Exception) {
            try {
                 val drawable = AppCompatResources.getDrawable(imageView.context, iconRes)?.mutate()
                 if (drawable != null) {
                 drawable.setTint(ifallBackColor)
                 imageView.setImageDrawable(drawable)
                }
            } catch (_: Exception) {}
        }

        if (iconRes == R.drawable.ic_sim_alert || !bOnlyOneSimAvailable) imageView.visibility = View.VISIBLE
        else imageView.visibility = View.GONE
    }

    fun launchAbout(activity: BaseSimpleActivity) {
        activity.startActivity(Intent(activity.applicationContext, AboutActivity::class.java))
    }

fun newsnotify(activity: BaseSimpleActivity, iType: Int = 0) {
    when (iType) {
      1 -> AppUpdateNotificationManager(activity).showSpecialNotification(clickAction = AppUpdateNotificationManager.ClickAction.OPEN_TIP, iType)
      2 -> AppUpdateNotificationManager(activity).showSpecialNotification(clickAction = AppUpdateNotificationManager.ClickAction.OPEN_TIP, iType)
      else -> AppUpdateNotificationManager(activity).showSpecialNotification(clickAction = AppUpdateNotificationManager.ClickAction.OPEN_MY_WEB_NEWS, iType)

    }
}

    fun isEmergencyOnlyLabel(label: String?): Boolean {

        if (label.isNullOrBlank()) return false

       // normalizace (lowercase + odstranění diakritiky)
        val normalized = Normalizer.normalize(label.lowercase(), Normalizer.Form.NFD)
            .replace(DIACRITICS_REMOVAL, "")   // odstranění diakritiky
            .replace(NON_LETTER_NUMBER_SPACE, " ") // odstranění symbolů
            .replace("\\s+".toRegex(), " ")
            .trim()

        // Klíčová slova a fráze (můžeš doplnit podle potřeby)
        val keywords = listOf(
            // angličtina
            "emergency", "emergency calls only",
            // čeština / slovensko
            "tisnov", "tisnova", "pouze tisnov", "jen tisnov",
            // němčina
            "notruf", "nur notruf", "nur notrufe",
            // španělština
            "llamadas de emergencia", "solo llamadas de emergencia",
            // francouzština
            "appels urgence", "appels d urgence",
            // italština
            "chiamate di emergenza",
            // portugalština
            "chamadas de emergencia",
            // nizozemština
            "noodoproep", "noodoproepen",
            // čínština / japonština / korejština – substring stačí
            "紧急", "緊急", "긴급"
        )

        // jednoduché testování
        for (kw in keywords) {
            if (normalized.contains(kw)) return true
        }

        // fallback pro zkrácené / zmršené texty (např. "EMERG ONLY")
        val fuzzyFragments = listOf("emerg", "notruf", "tisn", "urgent", "acil", "darurat")
        for (frag in fuzzyFragments) {
            if (normalized.contains(frag)) return true
        }

        return false
    }

}
