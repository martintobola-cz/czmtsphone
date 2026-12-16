package cz.mts.phone.activities

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.telecom.Call
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.*
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.children
import androidx.core.view.setPadding
import androidx.core.view.updatePadding
import androidx.fragment.app.FragmentManager
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import cz.mts.base.extensions.*
import cz.mts.base.extensions.baseConfig
import cz.mts.base.helpers.*
import cz.mts.base.helpers.PopupMenuColorizer.blendColors
import cz.mts.phone.R
import cz.mts.phone.activities.mtsGlobalAll.SIM_LABEL_REGEX
import cz.mts.phone.activities.mtsGlobalAll.buildSimInfo
import cz.mts.phone.activities.mtsGlobalAll.fakeAvatar
import cz.mts.phone.databinding.ActivityCallBinding
import cz.mts.phone.extensions.*
import cz.mts.phone.fragments.ConferenceFragment
import cz.mts.phone.helpers.*
import cz.mts.phone.models.AudioRoute
import cz.mts.phone.models.CallContact
import cz.mts.phone.models.CallFilterResult
import cz.mts.phone.recorder.CallRecordingManager
import me.grantland.widget.AutofitHelper
import cz.mts.base.extensions.baseConfig as config

class CallActivity : SimpleActivity(), CallSwipeHandler.Host {

    override var customNavBarLightIcons: Boolean? = null

    private val routeChooser by lazy { AudioOutputRoutingHelper(this) }
    private val callNotificationManager by lazy { CallNotificationManagerMTs2(this) }
    private val binding by viewBinding(ActivityCallBinding::inflate)

    private var answerPulseAnimator: ObjectAnimator? = null

    // ── NOVÉ: swipe handler a SMS overlay ────────────────────────────────────
    private val swipeHandler by lazy { CallSwipeHandler(binding, this) }
    private var smsOverlay: SmsQuickReplyOverlay? = null

    private val recBlinkHandler = Handler(Looper.getMainLooper())
    private var recBlinkRunning = false
    private var recBlinkRed = false

    private val dialingHandler = Handler(Looper.getMainLooper())
    private var dialingRunning = false
    private var dialingVisibleDots = 0
    private var dialingBaseText = ""
    private val dialingDots = "..."

    // zkratky pro include s poznámkami
    private val notesUi get() = binding.notesWrapper          // IncludeContactNotesBinding
    private val notesPanel get() = binding.notesWrapper.root  // samotné View panelu

    private var notesEditing = false
    private var notesContactId = 0L              // 0 = poznámka není načtená, nedá se editovat
    private var notesContactSource: String? = null
    private var notesOriginal = ""               // text naposledy načtený nebo uložený


    // ── NOVÉ: implementace CallSwipeHandler.Host ──────────────────────────────
    override fun onAcceptCall() = acceptCall()
    override fun onDeclineCall() = endCall()
    override fun getHostProperTextColor(): Int = getProperTextColor()
    override fun getHostDrawable(resId: Int): Drawable? = getDrawable(resId)
    override fun getHostColor(resId: Int): Int = getColor(resId)
    override val isRTLLayout: Boolean
        get() = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL

    //private var isSpeakerOn = false
    private var isMicrophoneOff = false
    private var isActivityEnded = false
    private var proximityWakeLock: PowerManager.WakeLock? = null
    private var screenOnWakeLock: PowerManager.WakeLock? = null
    private var callDuration = 0
    private val callDurationHandler = Handler(Looper.getMainLooper())
    private var viewsUnderDialpad = arrayListOf<Pair<View, Float>>()
    private var dialpadHeight = 0f
    private var iIntentType : Int = 0
    private var sIntentUUIDcall : String = ""
    private var sMyUUIDcall : String = ""
    private var sMyUUIDcallOverlay : String = "" //konkrétní nalistovaný živý hovor v overlay okně
    private var sMyUUIDcallOverlayList : List<String> = emptyList() //seznam všech živých hovorů pro overlay (mimo hlavní sMyUUIDcall !!)
    private val callContactAvatarHelper = CallContactAvatarHelper(this)
    private var sMyListPosition = 0 //číslo záznamu z sMyUUIDcallOverlayList zobrazené v overlay okně
    private val sConferenceFragmentTag = "ConferenceFragment"
    private var updating = false
    private var notesLoaded = false     // poznámku lze zobrazit/editovat (i prázdnou u neznámého čísla)
    private var notesSaving = false     // probíhá ukládání, nekopírovat do schránky


    override fun onCreate(savedInstanceState: Bundle?) {
        addLockScreenFlags()

        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        AutofitHelper.create(binding.callerNameLabel).apply {
            setMinTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.call_status_text_size))
            setMaxTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.caller_name_text_size))
        }

        AutofitHelper.create(binding.callerNumber).apply {
            setMinTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.call_status_min_text_size))
            setMaxTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.call_status_text_size))
        }

        handleIntent(intent)
        setVars()

        CallActivityUI.markVisible()

      //  setupEdgeToEdge(
      //      padTopSystem = listOf(binding.callHolder),
      //      padBottomSystem = listOf(binding.callHolder),
      //  )

        setupEdgeToEdge(
            padTopSystem = listOf(binding.callHolder),
            padBottomImeAndSystem = listOf(binding.callHolder),
        )

        initUI()

        CallManager.addListener(callCallback)
    }


    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        handleIntent(intent)

        if ((iIntentType == 100) && (!isActivityEnded)) {
            //sIntentUUIDcall je call, na kterém došlo ke změně, ale ten ná nezajímá, nepředáváme ho
            setMyUUIDcallOverlayList("")
        } else {
            setVars()
        }
        if (CallActivityUI.isPaused()) return  //protože se o to postará onResume
        onResumedUiSafe()
    }

    private fun onResumedUiSafe() {
        if (isConferenceOpen()) return
        resetUiState()
        updateState()
        startCallDurationUpdates()
    }


    override fun onResume() {
        customNavBarLightIcons = isLightBackground(getProperBackgroundColor())
        super.onResume()
        CallActivityUI.markVisible()
        onResumedUiSafe()
    }

    override fun onPause() {
        CallActivityUI.markPaused()
        super.onPause()
        stopDialingAnimation()
        stopCallDurationUpdates()
    }

    override fun onStop() {
        super.onStop()
        if (config.muteRingtoneOnBackground
            && !isChangingConfigurations
            && !isFinishing
            && powerManager.isInteractive
            && isAnyCallRinging()
        ) { muteRingingNow() }
    }

    override fun onDestroy() {
        rescueEditedNotes()
        CallActivityUI.markDestroyed()
        stopDialingAnimation()
        stopCallDurationUpdates()
        recBlinkHandler.removeCallbacks(recBusyTask)
        super.onDestroy()
        CallManager.removeListener(callCallback)

        stopAnswerPulse()

        smsOverlay?.dismiss()
        smsOverlay = null

        disableProximitySensor()
//        try {
//            audioManager.mode = AudioManager.MODE_NORMAL
//        } catch (_: Exception) {
//        }
        try {
            if (screenOnWakeLock?.isHeld == true) {
                screenOnWakeLock?.release()
            }
        } catch (_: Exception) {
        }

    }


    override fun onBackPressedCompat(): Boolean {

        if (smsOverlay != null) {
            dismissSmsOverlay()
            return true
        }

        if (notesPanel.isVisible()) {
            hideNotes()
            return true
        }

        if (binding.dialpadWrapper.isVisible()) {
            hideDialpad()
            return true
        }

        val fragment = supportFragmentManager.findFragmentByTag(sConferenceFragmentTag)
        if (fragment != null) {
            supportFragmentManager.popBackStack()
            supportFragmentManager.addOnBackStackChangedListener(object : FragmentManager.OnBackStackChangedListener {
                override fun onBackStackChanged() {
                    supportFragmentManager.removeOnBackStackChangedListener(this)
                    onResumedUiSafe()
                }
            })
            return true
        }
        // Allow minimizing active call - user can return via notification
        return false
    }

    private fun showConferenceFragment() {
        val containerId = R.id.conference_overlay_fragment

        // Pokud už fragment existuje, nic nedělej
        val existing = supportFragmentManager.findFragmentByTag(sConferenceFragmentTag)
        if (existing != null) return

        resetUiState(true)

        val fragment = ConferenceFragment()
        supportFragmentManager.beginTransaction()
            .replace(containerId, fragment, sConferenceFragmentTag)
            .addToBackStack(null)  // umožní zpět tlačítko zavřít fragment
            .commit()
    }


    private fun initButtons() = binding.apply {
        // ── ZMĚNA: swipe + click listenery callAccept/callDecline řeší CallSwipeHandler ──
        // V no-swipe režimu nastaví single-click, v swipe režimu double-click.
        // NENASTAVUJ zde callAccept/callDecline click listenery v swipe větvi –
        // přepsaly by double-click logiku v CallSwipeHandler (původní bug #2).
        swipeHandler.init(config.disableSwipeToAnswer)

        if (config.disableSwipeToAnswer) {
            startAnswerPulse()
        }

        callDeclineSms.beGone()
        callDeclineSms.setOnClickListener { showSmsQuickReply() }

        callEnd.setOnClickListener { endCall() }
        callToggleMicrophone.setOnClickListener { toggleMicrophone() }
        callToggleSpeaker.setOnClickListener { changeCallAudioRouteX(false) }
        callDialpad.setOnClickListener { toggleDialpadVisibility() }
        dialpadClose.setOnClickListener { hideDialpad() }
        callToggleHold.setOnClickListener { toggleHold() }
        callRecord.setOnClickListener { toggleRecording() }
        callNotes.setOnClickListener { toggleNotesVisibility() }
        notesWrapper.notesClose.setOnClickListener { hideNotes() }
        notesWrapper.notesEdit.setOnClickListener { if (notesEditing) saveNotesNow() else enterNotesEdit() }
        notesWrapper.notesDelete.setOnClickListener { deleteNotesNow() }
        updateRecordButton()

        //callAdd.beGone()
        //callAdd.setOnClickListener {
        // TODO
        //  Intent(applicationContext, DialpadActivity::class.java).apply {
        //      addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY)
        //      startActivity(this)
        //  }
        //}
        callSwap.setOnClickListener { callswap() }
        callMerge.setOnClickListener { callmerge() }
        callManage.setOnClickListener { showConferenceFragment() } // startActivity(Intent(this@CallActivity, ConferenceActivity::class.java))
        callSendSms.setOnClickListener { sendMessage() }

        // Tooltip při dlouhém podržení
        arrayOf(
            callToggleMicrophone, callDialpad,
            callToggleHold, callSwap, callMerge, callManage, callDeclineSms, callSendSms, callRecord, callNotes,
            notesWrapper.notesClose, notesWrapper.notesEdit, notesWrapper.notesDelete
        ).forEach { imageView ->
            imageView.setOnLongClickListener {
                if (!imageView.contentDescription.isNullOrEmpty()) {
                    toast("F1\uD83D\uDCA1: " + imageView.contentDescription.toString())
                }
                true
            }
        }

        callToggleSpeaker.setOnLongClickListener {
            changeCallAudioRouteX(true)
            true
        }


        // Inicializace dialpadu
        dialpadInclude.apply {
            dialpad0Holder.setOnClickListener { dialpadPressed('0') }
            dialpad1Holder.setOnClickListener { dialpadPressed('1') }
            dialpad2Holder.setOnClickListener { dialpadPressed('2') }
            dialpad3Holder.setOnClickListener { dialpadPressed('3') }
            dialpad4Holder.setOnClickListener { dialpadPressed('4') }
            dialpad5Holder.setOnClickListener { dialpadPressed('5') }
            dialpad6Holder.setOnClickListener { dialpadPressed('6') }
            dialpad7Holder.setOnClickListener { dialpadPressed('7') }
            dialpad8Holder.setOnClickListener { dialpadPressed('8') }
            dialpad9Holder.setOnClickListener { dialpadPressed('9') }
            dialpadPlusHolder.setOnClickListener { dialpadPressed('+') }
            dialpadAsteriskHolder.setOnClickListener { dialpadPressed('*') }
            dialpadHashtagHolder.setOnClickListener { dialpadPressed('#') }
            dialpadClearChar.setOnClickListener { clearChar(it) }
            dialpadClearChar.setOnLongClickListener { clearInput() }

            arrayOf(
                dialpad0Holder, dialpad1Holder, dialpad2Holder, dialpad3Holder,
                dialpad4Holder, dialpad5Holder, dialpad6Holder, dialpad7Holder,
                dialpad8Holder, dialpad9Holder, dialpadPlusHolder, dialpadAsteriskHolder, dialpadHashtagHolder
            ).forEach {
                it.background = ResourcesCompat.getDrawable(resources, R.drawable.pill_background, theme)
                it.background?.alpha = LOWER_ALPHA_INT
            }

            dialpad0Holder.setOnLongClickListener {
                dialpadPressed('+')
                true
            }
        }

        // Nastavení barev a pozadí u klávesnice dialpadu
        dialpadWrapper.setBackgroundColor(getProperBackgroundColor())
//            if (isSystemInDarkMode()) {
//                getProperBackgroundColor().lightenColor(2)
//            } else {
//                getProperBackgroundColor()
//            }
//
//        )

        notesWrapper.root.setBackgroundColor(ColorUtils.blendARGB(getProperBackgroundColor(), getProperTextColor(), 0.08f))
        arrayOf(
            notesWrapper.notesClose,
            notesWrapper.notesEdit,
            notesWrapper.notesDelete
        ).forEach { it.applyColorFilter(getProperPrimaryColor()) }
        setNotesEditable(notesEditing)   // výchozí stav = read only


        arrayOf(dialpadClose, callSimImage, dialpadClearChar).forEach {
            it.applyColorFilter(getProperTextColor())
        }

        val bgColor = getProperBackgroundColor()
        arrayOf(
            callToggleMicrophone, callToggleSpeaker, callDialpad,
            callToggleHold, callSwap, callMerge, callManage, callSendSms, callRecord, callNotes
        ).forEach {
            it.applyColorFilter(bgColor.getContrastColor())
            it.background.applyColorFilter(getCallButtonCircleColor(false))
        }

        callSimId.setTextColor(getProperTextColor().getContrastColor())
        dialpadInput.disableKeyboard()

        dialpadWrapper.onGlobalLayout {
            dialpadHeight = dialpadWrapper.height.toFloat()
        }
    }

    // ── NOVÉ: SMS quick reply overlay ─────────────────────────────────────────

    private fun showSmsQuickReply() {
        if (smsOverlay != null) return  // už zobrazeno

        val overlay = SmsQuickReplyOverlay(this).apply {
            listener = object : SmsQuickReplyOverlay.Listener {
                override fun onDeclineWithSms(message: String) {
                    sendQuickSms(message)
                    endCall()
                    dismissSmsOverlay()
                }
                override fun onDismissed() = dismissSmsOverlay()
            }
        }
        val root = findViewById<ViewGroup>(android.R.id.content)
        overlay.show(root)
        smsOverlay = overlay
    }

    private fun dismissSmsOverlay() {
        smsOverlay?.dismiss()
        smsOverlay = null
    }

    private fun sendQuickSms(message: String) {
        val call = CallManager.getCallById(sMyUUIDcall)
            if (call != null) {
                val callerNumber = call.details?.handle?.schemeSpecificPart
                if (!callerNumber.isNullOrBlank()) {
                    val subscriptionId = CallManager.getSubscriptionId(call)
                    if (subscriptionId != -2) {
                        if (DebugFlag.isDebugMode()) {
                            toast(message)
                            return
                        } else {
                            QuickSmsActivity.start(this, callerNumber, subscriptionId, message)
                            return
                        }
                    }
                }
            }
        toast(R.string.unknown_error_occurred)
    }

    // ── Zbytek beze změny ─────────────────────────────────────────────────────

    private fun dialpadPressed(char: Char) {
        CallManager.keypad(char, sMyUUIDcall)
        binding.dialpadInput.addCharacter(char)
    }

    private fun changeCallAudioRouteX(showRouteMenu : Boolean) {
        routeChooser.showChooserOrToggle(CallManager.getCallById(sMyUUIDcall), showRouteMenu)
    }


    private fun updateCallAudioState(route: AudioRoute?) {
        if (route != null) {
            isMicrophoneOff = audioManager.isMicrophoneMute
            updateMicrophoneButton()

            val isSpeakerOn = route == AudioRoute.SPEAKER  //"🔊"
            val isEarpieceOn = route == AudioRoute.EARPIECE //  "👂🏻"
            // val supportedAudioRoutes = CallManager.getSupportedAudioRoutes()
            binding.callToggleSpeaker.apply {
                if (isSpeakerOn) setImageResource(R.drawable.ic_volume_up_vector)
                //else setImageResource(R.drawable.ic_volume_down_vector)
                else if (isEarpieceOn) setImageResource(R.drawable.ic_volume_down_vector)
                else setImageResource(R.drawable.ic_headset_vector)
            }

            toggleButtonColor(binding.callToggleSpeaker, enabled = isSpeakerOn)
            //createOrUpdateAudioRouteChooser(supportedAudioRoutes, create = false)

            updateProximity()
            //if (isSpeakerOn) disableProximitySensor()
            //else enableProximitySensor()

        }
    }

    private fun toggleMicrophone() {
        isMicrophoneOff = !isMicrophoneOff

        // primární cesta – inCallService, pokud máme
        CallManager.inCallService?.setMuted(isMicrophoneOff)

        // fallback – AudioManager
        try {
            audioManager.isMicrophoneMute = isMicrophoneOff
        } catch (_: Exception) {}

        // finální sync (některé ROM to přepnou zpět)
        isMicrophoneOff = audioManager.isMicrophoneMute

        updateMicrophoneButton()
    }


    private fun updateMicrophoneButton() {
        toggleButtonColor(binding.callToggleMicrophone, isMicrophoneOff)
        binding.callToggleMicrophone.contentDescription = getString(if (isMicrophoneOff) R.string.turn_microphone_on else R.string.turn_microphone_off)
    }


    private fun startRecordingNow() {
        // Stav "start/úklid probíhá" drží CallRecordingManager (přežije znovuvytvoření aktivity).
        if (CallRecordingManager.isBusy()) return
        val number = CallManager.getCallById(sMyUUIDcall)?.details?.handle?.schemeSpecificPart.orEmpty()
        CallRecordingManager.startRecording(number.ifBlank { "call" }) { started ->
            runOnUiThread {
                if (!started) reportRecordingFailure()
                updateRecordButton()
            }
        }
        // Manager už je busy (nastavuje se synchronně) -> tlačítko se zakáže a hlídá se dokončení.
        updateRecordButton()
    }

    private fun reportRecordingFailure() {
        toast(R.string.recording_start_failed)
        val error = CallRecordingManager.lastError
        if (DebugFlag.isDebugMode() && error != null) copyToClipboard(error)
        
    }


    private fun toggleRecording() {
        if (!config.allowRecordCalls) return
        // Běží start nebo úklid po zastavení -> nic nespouštět ani nezastavovat.
        if (CallRecordingManager.isBusy()) return

        if (CallRecordingManager.isRecording()) {
            CallRecordingManager.stopRecording()
            updateRecordButton()
            return
        }
        startRecordingNow()
    }

    private fun updateRecordButton() {
        val allowRecording = config.allowRecordCalls
        binding.callRecord.beVisibleIf(allowRecording)

        if (!allowRecording) {
            if (CallRecordingManager.isRecording()) {
                CallRecordingManager.stopRecording()
            }
            stopRecBlink()
            return
        }

        val recording = CallRecordingManager.isRecording()
        if (recording) startRecBlink() else stopRecBlink()
        renderRecordIcon(recording)
        binding.callRecord.contentDescription =
            getString(if (recording) R.string.stop_call_recording else R.string.start_call_recording)

        // Během startu a úklidu je tlačítko zakázané. Callback startu patří původní instanci
        // aktivity, proto stav kontrolujeme opakovaně, dokud manager neskončí.
        recBlinkHandler.removeCallbacks(recBusyTask)
        if (CallRecordingManager.isBusy()) {
            binding.callRecord.isEnabled = false
            recBlinkHandler.postDelayed(recBusyTask, 300L)
        } else {
            binding.callRecord.isEnabled = true
        }
    }

    private val recBusyTask = Runnable {
        if (!isFinishing && !isDestroyed) updateRecordButton()
    }

    private fun toggleDialpadVisibility() {
        if (binding.dialpadWrapper.isVisible()) hideDialpad() else showDialpad()
    }

    private fun findVisibleViewsUnderDialpad(): Sequence<Pair<View, Float>> {
        return binding.ongoingCallHolder.children
            .filter { it is ImageView && it.isVisible() }
            .map { view -> Pair(view, view.alpha) }
    }

    private fun showDialpad() {
        binding.dialpadWrapper.apply {
            updatePadding(
                bottom = binding.root.bottom - binding.callEnd.top + resources.getDimensionPixelSize(R.dimen.activity_margin)
            )

            translationY = dialpadHeight
            alpha = 0f
            animate()
                .withStartAction { beVisible() }
                .setInterpolator(AccelerateDecelerateInterpolator())
                .setDuration(200L)
                .alpha(1f)
                .translationY(0f)
                .start()
        }

        viewsUnderDialpad.clear()
        viewsUnderDialpad.addAll(findVisibleViewsUnderDialpad())
        viewsUnderDialpad.forEach { (view, _) ->
            view.run {
                animate().scaleX(0f).alpha(0f).withEndAction { beGone() }.duration = 250L
                animate().scaleY(0f).alpha(0f).withEndAction { beGone() }.duration = 250L
            }
        }
    }

    private fun hideDialpad() {
        binding.dialpadWrapper.animate()
            .withEndAction { binding.dialpadWrapper.beGone() }
            .setInterpolator(AccelerateDecelerateInterpolator())
            .setDuration(200L)
            .alpha(0f)
            .translationY(dialpadHeight)
            .start()

        viewsUnderDialpad.forEach { (view, alpha) ->
            view.run {
                animate().withStartAction { beVisible() }.setInterpolator(OvershootInterpolator()).scaleX(1f).alpha(alpha).duration = 250L
                animate().withStartAction { beVisible() }.setInterpolator(OvershootInterpolator()).scaleY(1f).alpha(alpha).duration = 250L
            }
        }
    }


    private fun holdIconRefresh(call : Call?)
    {
        if (call == null) return
        val isOnHold = call.getStateCompat() == Call.STATE_HOLDING
        toggleButtonColor(binding.callToggleHold, isOnHold)
        binding.callToggleHold.contentDescription = getString(if (isOnHold) R.string.resume_call else R.string.hold_call)
        binding.holdStatusLabel.beVisibleIf(isOnHold)
    }

    private fun toggleHold(call : Call? = null) {
        if (call == null) CallManager.toggleHold(CallManager.getCallById(sMyUUIDcall))
        else CallManager.toggleHold(call)
        updateState()
    }


    @SuppressLint("ClickableViewAccessibility") // performClick() se volá níže v ACTION_UP, lint to i tak hlásí u ImageView
    private fun updateOtherPersonsInfo(callContact : CallContact, avatarUri: String?, isConference : Boolean, call: Call?) {
        binding.apply {

            callerNumber.setOnClickListener(null)
            callerNumber.isClickable = false

            // jednotná logika zobrazení (CallDisplayHelper) - stejná pro fullscreen, overlay i notifikaci
            val display = buildCallDisplay(this@CallActivity, call, callContact, config.hideNumberForSavedContact)

            callerNameLabel.beVisible()
            callerNameLabel.text = display.name
            val isHiddenNumber = display.isHidden  //skryté číslo (číslo chybí)
            // SMS tlačítko: jen pokud je povolené v nastavení a zároveň číslo není skryté
            if (config.swhowDeclineAndSMSbutton && !isHiddenNumber) {
                callDeclineSms.beVisible()
            } else {
                callDeclineSms.beGone()
            }

            if (display.numberVisible) {
                callerNumber.text = display.number
                callerNumber.beVisible()
                if (display.numberClickable) {
                    callerNumber.isClickable = true
                    callerNumber.setOnClickListener { FakeActivity.start(applicationContext, display.webNumber, CallManager.getSpamSourceByCall(call) ) }
                }
            } else {
                callerNumber.beGone()
            }
            //pokud je jméno hodně dlouhé, tak zmenšíme font a dáme tučný
            //sice callerNameLabel může být na dva řádky, ale u dlouhého jména původní text  ve velikosti "caller_name_text_size" vypadá hnusně
//            if (callerNameLabel.text.length > 16) {
//                callerNameLabel.setTextSize(
//                    TypedValue.COMPLEX_UNIT_PX,
//                    resources.getDimension(R.dimen.call_status_text_size)
//                )
//                callerNameLabel.typeface = Typeface.defaultFromStyle(Typeface.BOLD)
//            }  //zakomentováno, řeším knihovnou


            callerAvatar.beVisible()
            callerAvatar.apply {
                if (avatarUri.isNullOrEmpty()) {
                    if (isConference) setImageResource(R.drawable.conferenceavatar)
                    else if (DebugFlag.isEasterEggMode()) setImageBitmap(SimpleContactsHelper(this@CallActivity.baseContext).getCircularBitmapFromRID(R.drawable.karlavatar))
                    else if (isHiddenNumber) setImageResource(R.drawable.anonymousavatar) //setImageBitmap(SimpleContactsHelper(this@CallActivity.baseContext).getCircularBitmapFromRID(R.drawable.anonymousavatar))
                    else setImageDrawable(AvatarSource.drawable(this@CallActivity, AvatarSource.Kind.FAKE)) //setImageResource(R.drawable.fakeavatar)
                    setPadding(resources.getDimensionPixelSize(R.dimen.activity_margin))
                } else {
                    if (!isFinishing && !isDestroyed) {
                        Glide.with(this)
                            .load(avatarUri)
                            .apply(RequestOptions.circleCropTransform())
                            .into(this)
                    }
                }
            }
            lastAvatarContact = callContact
            callerAvatar.setOnTouchListener { v, event ->
                callerAvatarGestureDetector.onTouchEvent(event)
                if (event.action == MotionEvent.ACTION_UP) {
                    v.performClick()
                }
                true
            }
        }
    }

    private var onAvatarDoubleTap: (CallContact) -> Unit = { _ ->
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("start_tab", TAB_CONTACTS)
        }
        startActivity(intent)
    }

    private var lastAvatarContact: CallContact? = null

    private val callerAvatarGestureDetector by lazy {
        GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    lastAvatarContact?.let { onAvatarDoubleTap(it) }
                    return true
                }
            }
        )
    }

    private fun checkCalledSIMCard(call: Call?) {
        binding.callSimImage.beInvisible()
        binding.callSimId.beInvisible()

        val slot = CallManager.getSimSlotByCall(call)
        if (slot == 0) return

        val simColor = CallManager.getSimColorByCall(call)
        val simIndexId = CallManager.getSimIndexIdByCall(call)
        val index = slot - 1  // zpět na 0-based

        val acceptDrawableId = when (index) {
            0 -> R.drawable.ic_phone_one_vector
            1 -> R.drawable.ic_phone_two_vector
            else -> R.drawable.ic_phone_vector
        }

        val iconRes = if (index == 1) R.drawable.ic_sim2 else R.drawable.ic_sim1
        var useFallback = index !in 0..1

        try {
            if (!useFallback) {
                val drawable = AppCompatResources
                    .getDrawable(binding.callSimImage.context, iconRes)
                    ?.mutate()

                if (drawable != null) {
                    val fixedColor = simColor or 0xFF000000.toInt()
                    drawable.setTintMode(PorterDuff.Mode.SRC_IN)
                    drawable.setTint(fixedColor)
                    binding.callSimImage.setImageDrawable(drawable)
                    binding.callSimImage.applyColorFilter(fixedColor)
                    binding.callSimImage.beVisible()
                } else {
                    useFallback = true
                }
            }
        } catch (_: Exception) {
            useFallback = true
        }

        if (useFallback) {
            binding.callSimId.text = simIndexId.toString()
            binding.callSimId.beVisible()
            binding.callSimImage.beVisible()
            binding.callSimId.setTextColor(getProperBackgroundColor())
            binding.callSimImage.applyColorFilter(simColor)
        }
        //toast s infem o simce
        binding.callSimImage.setOnClickListener {simInfoToast(index)}
        binding.callSimId.setOnClickListener {simInfoToast(index)}

        try {
            val rippleBg = resources.getDrawable(R.drawable.ic_call_accept, theme) as RippleDrawable
            val layerDrawable = rippleBg.findDrawableByLayerId(R.id.accept_call_background_holder) as LayerDrawable
            layerDrawable.setDrawableByLayerId(R.id.accept_call_icon, getDrawable(acceptDrawableId))
            binding.callAccept.setImageDrawable(rippleBg)
        } catch (_: Exception) {}
    }

    private fun simInfoToast(simIndex : Int) {
        getAvailableSIMCardLabels()
            .sortedBy { it.indexid }
            .take(2)
            .forEachIndexed { index, simAccount ->
                if (index == simIndex) {
                    val match = SIM_LABEL_REGEX.find(simAccount.label)
                    val operator = match?.groups?.get(1)?.value ?: simAccount.label
                    val label = match?.groups?.get(2)?.value ?: ""
                    if (operator.isNotBlank() || label.isNotBlank())
                        toast(buildSimInfo(operator, label, true))
                }
            }
    }

    private fun updateCallState(call: Call) {
        val state = call.getStateCompat()

        when (state) {
            Call.STATE_RINGING, Call.STATE_SIMULATED_RINGING -> callRinging()
            Call.STATE_ACTIVE, Call.STATE_HOLDING -> callStartedOrHolded(call)
            Call.STATE_DISCONNECTED -> endCall()
            Call.STATE_CONNECTING, Call.STATE_DIALING -> initOutgoingCallUI()
            //TODO       Call.STATE_SELECT_PHONE_ACCOUNT -> showPhoneAccountPicker()
        }

        // Nastavení status textu
        val statusTextId = when (state) {
            Call.STATE_RINGING, Call.STATE_SIMULATED_RINGING -> R.string.is_calling
            Call.STATE_CONNECTING, Call.STATE_DIALING -> R.string.dialing
            // Call.STATE_HOLDING -> R.string.call_on_hold řeší se na jiném (holdStatusLabel)
            else -> null
        }

        binding.apply {
            callStatusLabel.beVisible()
            if (statusTextId == R.string.dialing || statusTextId == R.string.is_calling) {
                startDialingAnimation(statusTextId)
            } else {
                stopDialingAnimation()
                callStatusLabel.text = if (statusTextId != null) getString(statusTextId) else ""
            }

            var countryText = ""
            // Country label
            if (state == Call.STATE_RINGING || state == Call.STATE_SIMULATED_RINGING) {
                val incomingNumber = call.details.handle?.schemeSpecificPart.orEmpty()
                val region = if (incomingNumber.isNotBlank()) getCallRegion(call.details.accountHandle) else null
                countryText = PhoneNumberHelper.getCountryAndDescriptionWithFlag(incomingNumber, region, appLocale())
                country.text = countryText
            }
            country.beVisibleIf(countryText.isNotBlank())

            // Buttons
            val controlsEnabled =
                !isActivityEnded &&
                    (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING)
            callManage.beVisibleIf(!isActivityEnded && call.hasCapability(Call.Details.CAPABILITY_MANAGE_CONFERENCE))
            val isHoldAndActiveCalls = CallManager.hasActiveAndHoldCall()
            setActionButtonEnabled(callSwap, controlsEnabled && isHoldAndActiveCalls)
            setActionButtonEnabled(callMerge, controlsEnabled && isHoldAndActiveCalls)
            setActionButtonEnabled(callToggleHold,controlsEnabled)

            callSwap.beVisibleIf(isHoldAndActiveCalls)
            callMerge.beVisibleIf(isHoldAndActiveCalls)

            // zatím zakázáno během aktivního hovoru zobrazit // Tlačítko na odeslání SMS je vidět jen když hovor aktivně probíhá (ne při ringing/holding/dialing)
            val isCallActive = false                          //MTSX TODO//!isActivityEnded && state == Call.STATE_ACTIVE
            callSendSms.beVisibleIf(isCallActive)
            setActionButtonEnabled(callSendSms, isCallActive)

            holdIconRefresh(call)
        }
    }

    private fun updateState() {
        if (isConferenceOpen()) return
        updateRecordButton() // sync ikonu, kdyby nahrávání skončilo centrálně (např. hovor spadl)
        val callsCount = CallManager.getAliveCallsCount()
        var callMy = CallManager.getCallById(sMyUUIDcall)
        //kontrola na duchy
        val callsAllCount = sMyUUIDcallOverlayList.size + 1  // (+sMyUUIDcall )
        if (callsAllCount != callsCount) {
            sIntentUUIDcall = sMyUUIDcall
            iIntentType = 14
            setVars()
        }

        if (callMy == null) {
            if (callsCount < 1) {
                activityEnded(true)
                return
            } else {
                sIntentUUIDcall = ""
                iIntentType = 0
                setVars()

                callMy = CallManager.getCallById(sMyUUIDcall)
                if (callMy == null) {
                    activityEnded(true)
                    return
                }
            }
        }
        updateCallContactInfo(CallManager.getCallById(sMyUUIDcall))

        val callsOverlayCount = sMyUUIDcallOverlayList.size

        binding.apply {
            controlsSingleCall.beVisible()
            topOverlay.beVisibleIf(callsOverlayCount >= 1)
            callNotification.notificationPageLeft.beInvisible()
            callNotification.notificationPageRight.beInvisible()
            callStatusLabel.beVisible()
        }

        updateCallState(callMy)

        //sedí zobrazená notifikace s hovorem v UI
        //problém je, že CallActivityUI.sUUIDonNotification vyplní notifikace těsně před zobrazením a to už může
        // být UI dávno nahoře a tak zavolá znovupřekreslení notifikace, ale to asi ničemu nevadí...
        if (badIntegrity())  changeNotification(callMy)


        updateCallAudioState(CallManager.getCallAudioRoute())


        if (callsOverlayCount >= 1) { //existuje něco pro overlay ?
            var iPosition = 0
            for (i in sMyUUIDcallOverlayList.indices) {
                iPosition += 1
                sMyUUIDcallOverlay = sMyUUIDcallOverlayList[i]
                val call = CallManager.getCallById(sMyUUIDcallOverlay)
                if (sMyListPosition <= 0) sMyListPosition = 1
                if (sMyListPosition >= callsOverlayCount) sMyListPosition = callsOverlayCount
                if (callsOverlayCount != sMyListPosition) continue //přeskočíme na další
                //záznam vyhovuje tomu co se má zobrazit v overlay
                getCallContact(applicationContext, call) { contact ->
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        // jednotná logika zobrazení (CallDisplayHelper) - stejná pro fullscreen, overlay i notifikaci
                        val display = buildCallDisplay(this@CallActivity, call, contact, config.hideNumberForSavedContact)
                        val isUnknown = display.isHidden
                        binding.apply {
                            val callerName = display.name
                            val callerNumber = display.number

                            val callstate = call.getStateCompat()
                            val isNotSupported = callstate == Call.STATE_DISCONNECTING
                                || callstate == Call.STATE_DISCONNECTED
                                || callstate == Call.STATE_AUDIO_PROCESSING
                                || callstate == Call.STATE_NEW
                                || callstate == Call.STATE_PULLING_CALL
                                || callstate == Call.STATE_SELECT_PHONE_ACCOUNT

                            if (isNotSupported) return@runOnUiThread

                            val bCanBeAccepted = callstate == Call.STATE_HOLDING || callstate == Call.STATE_RINGING || callstate == Call.STATE_SIMULATED_RINGING

                            val contentTextId = when (callstate) {
                                Call.STATE_RINGING, Call.STATE_SIMULATED_RINGING -> R.string.call_type1_mts
                                Call.STATE_HOLDING -> R.string.call_on_hold
                                Call.STATE_CONNECTING, Call.STATE_DIALING -> R.string.dialing
                                Call.STATE_ACTIVE -> R.string.mts_active_call
                                else -> R.string.mts_none
                            }

                            callNotification.notificationPageLeft.beVisibleIf(sMyListPosition > 1)
                            callNotification.notificationPageRight.beVisibleIf(sMyListPosition != callsOverlayCount)

                            val dpx = dpToPx(10)
                            callNotification.notificationHolder.setPadding(
                                dpx,
                                dpx,
                                dpx,
                                dpx
                            )

                            val highlightsButtons = config.highlightCallButtons
                            //invertovat barvy
                            //pokud je aktivní volba zvýraznění tak dáme žluté pozadí a černé tlčítka a text ať je to dobře vidět
                            val colorBackgroundOverlay = if (!highlightsButtons) withCcAlpha(getProperTextColor())
                                                         else withCcAlpha(Color.parseColor("#FFC90E"))
                            val colorTextOverlay = if (!highlightsButtons) getProperBackgroundColor()
                                                   else withCcAlpha(Color.parseColor("#000000"))
                            val colorStatusOverlay = if (!highlightsButtons) getProperPrimaryColor()
                                                      else withCcAlpha(Color.parseColor("#7F7F7F"))

                            val bg = topOverlay.background
                            if (bg is GradientDrawable) bg.setColor(colorBackgroundOverlay)
                            else topOverlay.setBackgroundColor(colorBackgroundOverlay)

                            callNotification.notificationCallerName.setTextColor(colorTextOverlay)
                            callNotification.notificationPhoneNumber.setTextColor(colorTextOverlay)
                            callNotification.notificationSimInfo.setTextColor(colorTextOverlay)
                            callNotification.notificationCallStatus.setTextColor(colorStatusOverlay)

                            callNotification.notificationCallerName.setText(callerName)
                            callNotification.notificationPhoneNumber.setText(callerNumber)

                            if (!display.numberVisible) callNotification.notificationPhoneNumber.beGone()
                            else callNotification.notificationPhoneNumber.beVisible()

                            val iSimSlot = CallManager.getSimSlotByCall(call)
                            val simText = if ((iSimSlot) == 1) "📞¹ "
                                          else if ((iSimSlot) == 2) "📞² "
                                          else ""
                            callNotification.notificationSimInfo.setText(simText)
                            if (iSimSlot == 0) callNotification.notificationSimInfo.beGone()
                            else callNotification.notificationSimInfo.beVisible()

                            val statusText = getString(contentTextId) +
                                if (contentTextId == R.string.dialing) "..." else ""
                            callNotification.notificationCallStatus.setText(statusText)
                            if (bCanBeAccepted)  {
                                callNotification.notificationAcceptCall.beVisible()
                                callNotification.notificationButtonsGap.beVisible()
                            }
                            else {
                                callNotification.notificationAcceptCall.beGone()
                                callNotification.notificationButtonsGap.beGone()
                            }

                            //pozadí tlačítek, aby to hezky ladilo s textem
                            (callNotification.notificationAcceptCall.background.mutate() as? GradientDrawable)
                                ?.setColor(colorTextOverlay)
                            (callNotification.notificationDeclineCall.background.mutate() as? GradientDrawable)
                                ?.setColor(colorTextOverlay)

                            callNotification.notificationAcceptCall.setImageResource(R.drawable.ic_phone_green_vector)
                            callNotification.notificationDeclineCall.setImageResource(R.drawable.ic_phone_down_red_vector)

                            val callContactAvatar = if (CallManager.isConference(call)) fakeAvatar(this@CallActivity, R.drawable.conferenceavatar)
                            else if (DebugFlag.isEasterEggMode()) fakeAvatar(this@CallActivity, R.drawable.karlavatar)
                            else if (isUnknown) fakeAvatar(this@CallActivity, R.drawable.anonymousavatar)
                            else callContactAvatarHelper.getCallContactAvatar(contact, false) ?: AvatarSource.bitmap(this@CallActivity, AvatarSource.Kind.FAKE) //fakeAvatar(this@CallActivity, R.drawable.fakeavatar)
                            callNotification.notificationThumbnail.setImageBitmap(SimpleContactsHelper(this@CallActivity.baseContext).getCircularBitmap(callContactAvatar))

                            val openOverlayClick = View.OnClickListener {
                                switchCallOverlay(call)
                            }
                            callNotification.notificationHolder.setOnClickListener(openOverlayClick)
                            callNotification.notificationContentHolder.setOnClickListener(openOverlayClick)

                            callNotification.notificationAcceptCall.setOnClickListener {
                                //test na hold hovor,
                                if (call.getStateCompat() == Call.STATE_HOLDING) CallManager.toggleHold(call)
                                else if (call.getStateCompat() == Call.STATE_RINGING || call.getStateCompat() == Call.STATE_SIMULATED_RINGING) CallManager.accept(call)
                            }
                            callNotification.notificationDeclineCall.setOnClickListener {
                                CallManager.reject(call)
                            }
                            callNotification.notificationPageLeft.setOnClickListener {
                                sMyListPosition -= 1
                                updateState()
                            }
                            callNotification.notificationPageRight.setOnClickListener {
                                sMyListPosition += 1
                                updateState()
                            }
                        }
                    }
                }
            }
        }
    }

    //tady call service nezafunguje, takže musíme patchnout i notifikaci
    private fun switchCallOverlay(call : Call?) {
        val stateNow = call?.getStateCompat() ?: return
        if (!isFinishing && !isDestroyed && stateNow != Call.STATE_DISCONNECTING && stateNow != Call.STATE_DISCONNECTED) {
//        if (call != null && !isFinishing && !isDestroyed && stateNow != Call.STATE_DISCONNECTING && stateNow != Call.STATE_DISCONNECTED) {
            iIntentType = 14
            sIntentUUIDcall = sMyUUIDcallOverlay
            setVars()
            changeNotification(call)
            onResumedUiSafe()
        }
    }

    private fun changeNotification(call : Call?) {
        if (call == null) return
        val stateNow = call.getStateCompat()
        if (!isFinishing && !isDestroyed && stateNow != Call.STATE_DISCONNECTING && stateNow != Call.STATE_DISCONNECTED) {
            val canBeAccepted = stateNow == Call.STATE_RINGING || stateNow == Call.STATE_SIMULATED_RINGING
            callNotificationManager.doNotification(call, false, false, false, canBeAccepted)
        }
    }

    private fun updateCallContactInfo(call: Call?) {
        getCallContact(applicationContext, call) { contact ->
            val isConference = CallManager.isConference(call)
            val avatar = if (!isConference) contact.photoUri else null
            val hasContact = contact.id in 1..Int.MAX_VALUE.toLong()
            val canHaveNotes = !isConference

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread

                binding.callNotes.beVisibleIf(canHaveNotes)
                if (!canHaveNotes) clearNotes()
                else if (!hasContact && !notesEditing) {          // neznámé číslo: prázdná poznámka
                    notesLoaded = true
                    notesContactId = 0L
                    notesContactSource = null
                    notesOriginal = ""
                    setNotesText("")
                }

                updateOtherPersonsInfo(contact, avatar, isConference, call)
                checkCalledSIMCard(call)
            }

            if (canHaveNotes && hasContact) {
                val id = contact.id
                val source = contact.source
                ContactNotesHelper.getNotesAsync(applicationContext, id, source) { notes ->
                    if (isFinishing || isDestroyed) return@getNotesAsync
                    if (CallManager.getIdByCall(call) != sMyUUIDcall) return@getNotesAsync
                    if (notesEditing) return@getNotesAsync
                    if (notes == null) {
                        notesLoaded = false
                        notesOriginal = ""
                        setNotesText("")
                        return@getNotesAsync
                    }
                    notesLoaded = true
                    notesContactId = id
                    notesContactSource = source
                    notesOriginal = notes
                    setNotesText(notes)
                }
            }
        }
    }


    private fun acceptCall() {
        CallManager.accept(sMyUUIDcall)
        stopAnswerPulse()
    }


    private fun initOutgoingCallUI() {
        updateProximity()//enableProximitySensor()
        binding.incomingCallHolder.beGone()
        binding.ongoingCallHolder.beVisible()
        binding.callEnd.beVisible()
    }

    private fun callRinging() {
        binding.incomingCallHolder.beVisible()

    }

    private fun sendMessage() {
        val number = CallManager.getCallById(sMyUUIDcall)?.details?.handle?.schemeSpecificPart.orEmpty()
        if (number.isBlank()) return
        launchSendSMSIntent(number)
    }

    private fun callswap() {
        CallManager.swap(sMyUUIDcall, sMyUUIDcallOverlay)
    }

    private fun callmerge() {
        CallManager.merge(sMyUUIDcall, sMyUUIDcallOverlay)
    }

    private fun callStartedOrHolded(call: Call) {
        updateProximity()//enableProximitySensor()
        binding.incomingCallHolder.beGone()
        binding.ongoingCallHolder.beVisible()
        binding.callEnd.beVisible()
    }

    private fun startCallDurationUpdates() {
        callDurationHandler.removeCallbacks(updateCallDurationTask)
        callDurationHandler.post(updateCallDurationTask)
    }

    private fun stopCallDurationUpdates() {
        callDurationHandler.removeCallbacks(updateCallDurationTask)
    }


    //TODO  XXXXXXXXX  sIntentUUIDcall ????
//    private fun showPhoneAccountPicker() {
//        if (callContact != null) {
//            getHandleToUse(intent, callContact!!.number) { handle ->
//                CallManager.getCallById(sIntentUUIDcall)?.phoneAccountSelected(handle, false)
//            }
//        }
//    }

    private fun endCall() {
        stopDialingAnimation()
        rescueEditedNotes()
        CallManager.reject(sMyUUIDcall)
        sMyUUIDcall = ""
        sMyUUIDcallOverlay = ""
        sMyUUIDcallOverlayList = emptyList()
        sMyUUIDcall = ""
        stopAnswerPulse()

        if (isActivityEnded)  return

        if (CallManager.getAliveCallsCount() == 0)  //zbytečné shazovat, protože service během okmažiku znovu hodí intent
        {
            activityEnded(false)
            runOnUiThread {
                if (callDuration > 0) {
                    disableAllActionButtons()
                    @SuppressLint("SetTextI18n")
                    binding.callStatusLabel.text = "${callDuration.getFormattedDuration()} (${getString(R.string.call_ended)})"
                    //Handler(mainLooper).postDelayed(3000) {
                    activityEnded(true)
                    //}
                } else {
                    disableAllActionButtons()
                    binding.callStatusLabel.text = getString(R.string.call_ended)
                    activityEnded(true)
                }
            }
        } else {initUI()}
    }

    private fun activityEnded(bFinish : Boolean = false) {
        rescueEditedNotes()
        CallActivityUI.markDestroyed()
        isActivityEnded = true
        if (bFinish) safeFinishAndRemoveTask()
    }

    private fun safeFinishAndRemoveTask() {
        CallActivityUI.markDestroyed()
        try {
            if (intent != null) {
                finishAndRemoveTask()
            } else {
                finish()
            }
        } catch (_: Exception) {
            finish()
        }
    }

    private fun onCallAudioStateChanged(route: AudioRoute?) {
        updateCallAudioState(route)
    }

    private val callCallback = object : CallManagerListener {
        //    override fun onStateChanged() {
        //        updateState()
        //    }

        override fun onCallFilterResult(call : Call, result: CallFilterResult) {
            runOnUiThread { updateState() }
        }

        override fun onAudioStateChanged(audioState: AudioRoute) {
            onCallAudioStateChanged(audioState)
        }

        //     override fun onPrimaryCallChanged(call: Call) {
        //         callDurationHandler.removeCallbacks(updateCallDurationTask)
        //         updateCallContactInfo(call)
        //         //updateState()
        //     }
    }

    private val updateCallDurationTask = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            val call = CallManager.getCallById(sMyUUIDcall) ?: return
            callDuration = call.getCallDuration()
            if (callDuration >= 1) {
                if (badIntegrity()) {
                    if (!updating) {
                        updating = true
                        updateState()
                    }
                }
                binding.callStatusLabel.text = callDuration.getFormattedDuration()
            }
            callDurationHandler.postDelayed(this, 1000)
        }
    }


    @SuppressLint("NewApi")
    private fun addLockScreenFlags()
    {
        // modernní API (O MR1+)
        if (isOreoMr1Plus())
        {
            try {
                // zavolat co nejdříve, ještě před setContentView
                if (isOreoMr1Plus()) {
                    setShowWhenLocked(true)
                    setTurnScreenOn(true)
                }
            } catch (ignored: Exception) {
            }
        } else {
            // fallback pro starší verze
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    or WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
                    or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }

        if (!isUpsideDownCakePlus()) { //novým API vadí a nedovolí zobrazit přes zamknutou obrazovku fullscreen
            // Pokusíme se dismissnout keyguard (pokud je API dostupné)
            try {
                if (isOreoPlus()) {
                    keyguardManager.requestDismissKeyguard(this, null)
                }
            } catch (ignored: Exception) {
            }
        }

        // krátké držení wake locku, aby se obrazovka rozsvítila
        try {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } catch (e: Exception) {
        }
    }

    private fun updateProximity() {
        updateScreenPolicy()
        val r = CallManager.getCallAudioRoute() ?: return
        if (r == AudioRoute.EARPIECE && !isCurrentCallRinging()) enableProximitySensor()
        else disableProximitySensor()
    }

    private fun isCurrentCallRinging(): Boolean = isRinging(sMyUUIDcall)

    private fun isAnyCallRinging(): Boolean =
        isRinging(sMyUUIDcall) || sMyUUIDcallOverlayList.any { isRinging(it) }

    private fun isRinging(callId: String): Boolean {
        val state = CallManager.getCallById(callId)?.getStateCompat()
        return state == Call.STATE_RINGING || state == Call.STATE_SIMULATED_RINGING
    }

    private fun updateScreenPolicy() {
        if (config.allowScreenOn) return
        val keepOn = isAnyCallRinging() || CallManager.getCallAudioRoute() == AudioRoute.SPEAKER
        if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun enableProximitySensor() {
        if (config.disableProximitySensor) return

        if (proximityWakeLock?.isHeld == true) return

        proximityWakeLock = powerManager.newWakeLock(
            PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
            MY_APP_NAME_GOOGLE_ID+":proximity"
        ).apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun disableProximitySensor() {
        proximityWakeLock?.let { wl ->
            if (wl.isHeld) wl.release()
        }
        proximityWakeLock = null
    }


    private fun disableAllActionButtons() {
        (binding.ongoingCallHolder.children + binding.callEnd)
            .filter { it is ImageView && it.isVisible() }
            .forEach { view ->
                setActionButtonEnabled(button = view as ImageView, enabled = false)
            }
    }

    private fun setActionButtonEnabled(button: ImageView, enabled: Boolean) {
        button.apply {
            isEnabled = enabled
            alpha = if (enabled) 1.0f else LOWER_ALPHA
        }
    }

    private fun realBgButtonColor(enabled: Boolean): Int {
        val screenBg = getProperBackgroundColor()
        val circleColor = getCallButtonCircleColor(enabled)
        //skutečná barva co vidí uživatel dána splynutím barvy v popředí, pozadí a průhlednosti
        return  blendColors(screenBg, circleColor)
    }

    private fun toggleButtonColor(view: ImageView, enabled: Boolean) {
        val realBgColor = realBgButtonColor(enabled)
        view.background.applyColorFilter(getCallButtonCircleColor(enabled))
        val iconColor = if (enabled && !baseConfig.highlightCallButtons) getProperPrimaryColor()
                        else realBgColor.getContrastColor() //toto vlastně odpovídá barvě ikon v action menu
        view.applyColorFilter(iconColor)
    }

    private fun clearChar(view: View) {
        binding.dialpadInput.dispatchKeyEvent(getKeyEvent(KeyEvent.KEYCODE_DEL))
    }


    private fun clearInput(): Boolean {
        binding.dialpadInput.setText("")
        return true
    }

    //zodpovědný za naplnění sIntentUUIDcall a iIntentType
    private fun handleIntent(intent: Intent) {

        //iIntentType = 1 - aktivní hovor v sIntentUUIDcall zobrazit na fullscreenu
        //  = 5 - hovor sIntentUUIDcall, který má jít jako první do overlay, nikoliv zrušit probíhající call !
        //  = 10 - hovor z sIntentUUIDcall je jediný, takže zobrazot na fulscreenu, ostatní žádné nejsou
        //  = 11, 12, 13, ťuknul na notifikaci a chce tedy zobrazit fullscreen, hovor je v sIntentUUIDcall
        //  = 100 - pouze malý refresh, protože některý hovor se stal HOLDING anebo změny v konferenci (PARENT, CHILD)
        //  = 0 - žádný hovor k zobrazení anebo se spustila aktivita bez intentu

        iIntentType = 0
        sIntentUUIDcall = ""

        //výchozí kdyby žádný intent nebyl předán
        val callForUI = CallManager.getCallForUIblind() ?: return
        sIntentUUIDcall = CallManager.getIdByCall(callForUI) ?: ""

        val extras = intent.extras ?: return
        //standardní cesta jediného živého hovoru přes callservice
        iIntentType = if (extras.getBoolean("from_incall_service", false)) 10
        //volání UI přes ťuknutí na notifikaci
        else if (extras.getBoolean("from_doNotification", false)) 13
        //volání UI přes ťuknutí na notifikaci
        else if (extras.getBoolean("from_startNotificationAsync", false)) 11
        //volání UI přes ťuknutí na notifikaci
        else if (extras.getBoolean("from_updateNotificationWithContact", false)) 12
        //nově aktivní hovor (měl by se ihned zobrazit na fullscreenu), vyvolá ho zelené tlačítko na notifikaci
        else if (extras.getBoolean("from_incall_service_high_priority", false)) 1
        //objevil se nový hovor (příchozí či odchozí), ale máme jiné živé hovory
        else if (extras.getBoolean("from_incall_service_new_inout_call", false)) 5
        //jeden nebo více hovorů na stacku po odebrání hovoru a tento, který se předává by se měl zobrazit
        else if (extras.getBoolean("from_incall_service_remove", false)) 1
        //některý hovor se stal HOLDING anebo změny v konferenci (PARENT, CHILD)
        else if (extras.getBoolean("from_incall_service_nochange", false)) 100
        // no_call, žádný hovor k zobrazení anebo se spustila aktivita bez intentu
        else 0

        val sUUIDcall = extras.getString(CALLUUID).orEmpty()
        if (sUUIDcall.isBlank()) return
        //hovor z intentu
        sIntentUUIDcall = sUUIDcall

        //pokud jdeme do fullscreenu z kliku na notifikaci, tak notifikaci musíme degradovat jinak bude překrývat fullscreen
        if (iIntentType == 11 || iIntentType == 12 || iIntentType == 13)
            changeNotification(CallManager.getCallById(sIntentUUIDcall))

    }

    private fun initUI() = binding.apply {
        updateTextColors(binding.callHolder)
        initButtons()
//        audioManager.mode = AudioManager.MODE_IN_CALL
    }

    private fun restoreButtonsUnderDialpad() {
        viewsUnderDialpad.forEach { (v, a) ->
            v.animate().cancel()
            v.scaleX = 1f
            v.scaleY = 1f
            v.alpha = a
            v.visibility = View.VISIBLE
        }
        viewsUnderDialpad.clear()
        binding.dialpadWrapper.animate().cancel()
        binding.dialpadWrapper.alpha = 1f
        binding.dialpadWrapper.translationY = 0f
        notesPanel.animate().cancel()
        notesPanel.alpha = 1f
        notesPanel.translationY = 0f
    }

    private fun resetUiState(conferenceIsOn : Boolean = false) = binding.apply {
        dialpadInput.setText("")
        restoreButtonsUnderDialpad()
        if (conferenceIsOn) conferenceOverlayFragment.beVisible()
        else conferenceOverlayFragment.beGone()
        // Incoming / ongoing
        incomingCallHolder.beGone()
        ongoingCallHolder.beGone()
        // Overlay
        topOverlay.beGone()
        callNotification.notificationPageLeft.beGone()
        callNotification.notificationPageRight.beGone()
        // Hold / multi-call
        onHoldStatusHolder.beGone()
        controlsSingleCall.beGone()
        controlsTwoCalls.beGone()
        // Dialpad
        dialpadWrapper.beGone()
        if (!notesEditing) notesWrapper.root.beInvisible()
        // Buttons default
        callEnd.beGone()
        callerAvatar.beGone()
        callerNumber.beGone()
        callerNameLabel.beGone()
        callSimImage.beGone()
        callSimId.beGone()
        callStatusLabel.beGone()
        holdStatusLabel.beGone()
        country.beGone()
    }

    private fun setVars() {

        val previousCallId = sMyUUIDcall

        sMyListPosition = 0
        //sMyUUIDcall = ""
        sMyUUIDcallOverlay = ""

        val callMy: Call? = when {
            iIntentType == 0 ->
                CallManager.getCallForUIblind()

            iIntentType != 5 ->
                CallManager.getCallById(sIntentUUIDcall)

            else -> null //intenType 5 - více hovorů
            //           CallManager.getCallById(CallActivityUI.sUUIDonNotification)  //necháme prioritně ten, který je na notifikaci
        }

        if (iIntentType != 5) {
            sMyUUIDcall =
                CallManager.getIdByCall(callMy)
                    ?: CallManager.getIdByCall(CallManager.getCallForUIblind())
                        .orEmpty()
        } //pokud je 5 tak necháváme co v proměnné sMyUUIDcall bylo

        if (previousCallId.isNotBlank() && previousCallId != sMyUUIDcall) rescueEditedNotes()

        if (sMyUUIDcall.isBlank()) {
            activityEnded(true)
            return
        }

        CallActivityUI.sUUIDonUI = sMyUUIDcall
        CallActivityUI.bUUIDonUIConference = CallManager.isConference(CallManager.getCallById(sMyUUIDcall))
        updating = false
        if (sMyUUIDcall == sIntentUUIDcall) sIntentUUIDcall = ""
        setMyUUIDcallOverlayList(sIntentUUIDcall)

    }


    private fun setMyUUIDcallOverlayList(sIntentData : String) {
        val calls = CallManager.getAliveCallsCount()
        sMyUUIDcallOverlayList =
            if (sIntentData.isEmpty() && calls <= 1) emptyList()
            else CallManager.buildOrderedCallIdList(false, sMyUUIDcall, sIntentData)
    }

    private fun withCcAlpha(color: Int): Int {
        return (color and 0x00FFFFFF) or (0xCC shl 24)
    }

    private fun badIntegrity(): Boolean {
        if (CallActivityUI.sUUIDonUI.isBlank()) return true
        if (CallActivityUI.sUUIDonNotification != CallActivityUI.sUUIDonUI) return true
        if (CallActivityUI.bUUIDonNotificationConference != CallActivityUI.bUUIDonUIConference) return true
        return false
    }

    private fun startAnswerPulse() {
        answerPulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
            binding.callAccept,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.15f, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.15f, 1f)
        ).apply {
            duration = 900
            repeatCount = ObjectAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun stopAnswerPulse() {
        answerPulseAnimator?.cancel()
        answerPulseAnimator = null
        binding.callAccept.scaleX = 1f
        binding.callAccept.scaleY = 1f
    }

    private fun isConferenceOpen(): Boolean =
        supportFragmentManager.findFragmentByTag(sConferenceFragmentTag) != null


    private val recBlinkTask = object : Runnable {
        override fun run() {
            if (!recBlinkRunning || isFinishing || isDestroyed) return
            if (!CallRecordingManager.isRecording()) {   // nahrávání skončilo (hovor spadl apod.)
                updateRecordButton()
                return
            }
            recBlinkRed = !recBlinkRed
            renderRecordIcon(true)
            recBlinkHandler.postDelayed(this, 1000L)
        }
    }

    private fun startRecBlink() {
        if (recBlinkRunning) return
        recBlinkRunning = true
        recBlinkRed = true                               // začne rovnou červeně
        recBlinkHandler.postDelayed(recBlinkTask, 1000L)
    }

    private fun stopRecBlink() {
        recBlinkRunning = false
        recBlinkRed = false
        recBlinkHandler.removeCallbacks(recBlinkTask)
    }

    private fun renderRecordIcon(recording: Boolean) {
        val btn = binding.callRecord
        btn.background.applyColorFilter(getCallButtonCircleColor(recording))

        if (recording) {
            val frame = AppCompatResources.getDrawable(this, R.drawable.ic_call_rec_vector)?.mutate()
            val back = AppCompatResources.getDrawable(this, R.drawable.ic_call_rec_blink_vector)?.mutate()
            if (frame != null && back != null) {
                val iconColor = if (!baseConfig.highlightCallButtons) getProperPrimaryColor()
                                else realBgButtonColor(true).getContrastColor()
                frame.setTint(iconColor)
                back.setTint(if (recBlinkRed) Color.RED else Color.WHITE)
                btn.clearColorFilter()   // jinak by filtr přebarvil i spodní vrstvu
                btn.setImageDrawable(LayerDrawable(arrayOf(back, frame)))
                return
            }
        }
        btn.setImageResource(R.drawable.ic_call_rec_vector)
        toggleButtonColor(btn, recording)
    }


    private val dialingTask = object : Runnable {
        override fun run() {
            if (!dialingRunning || isFinishing || isDestroyed) return

            val text = SpannableString(dialingBaseText + dialingDots)
            val firstHidden = dialingBaseText.length + dialingVisibleDots
            if (dialingVisibleDots < dialingDots.length) {
                text.setSpan(
                    ForegroundColorSpan(Color.TRANSPARENT),
                    firstHidden, text.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            binding.callStatusLabel.text = text

            val atEnd = dialingVisibleDots >= dialingDots.length
            dialingVisibleDots = if (atEnd) 0 else dialingVisibleDots + 1
            dialingHandler.postDelayed(this, if (atEnd) 500L else 300L)
        }
    }

    private fun startDialingAnimation(textResId: Int) {
        val base = getString(textResId)
        if (dialingRunning && dialingBaseText == base) return   // stejný text už běží, nerestartovat

        dialingHandler.removeCallbacks(dialingTask)
        dialingRunning = true
        dialingVisibleDots = 0
        dialingBaseText = base
        dialingHandler.post(dialingTask)
    }

    private fun stopDialingAnimation() {
        dialingRunning = false
        dialingHandler.removeCallbacks(dialingTask)
    }

    private fun toggleNotesVisibility() {
        if (notesPanel.isVisible()) hideNotes() else showNotes()
    }
    private fun updateNotesDeleteVisibility() {
        notesUi.notesDelete.beVisibleIf(notesEditing || notesUi.notesInput.value.isNotEmpty())
    }

    private fun setNotesText(text: String) {
        notesUi.notesInput.setText(text)
        updateNotesDeleteVisibility()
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
            contentDescription = getString(if (editable) R.string.notes_save else R.string.notes_edit)
        }
        updateNotesDeleteVisibility()
    }

    private fun enterNotesEdit() {
        setNotesEditable(true)
        notesUi.notesInput.post { showKeyboard(notesUi.notesInput) }
    }

    private fun saveNotesNow() {

        hideKeyboard()

        if (!notesLoaded) return
        val text = notesUi.notesInput.value

        if (notesContactId == 0L) {          // neznámé číslo
            saveNotesForUnknownNumber(text)
            return
        }

        notesSaving = true
        notesUi.notesEdit.isEnabled = false
        ContactNotesHelper.saveNotesAsync(applicationContext, notesContactId, notesContactSource, text) { ok ->
            notesSaving = false
            if (isFinishing || isDestroyed) return@saveNotesAsync
            notesUi.notesEdit.isEnabled = true
            if (ok) {
                notesOriginal = text
                setNotesEditable(false)
            } else {
                toast(R.string.unknown_error_occurred)
            }
        }
    }

    private fun saveNotesForUnknownNumber(text: String) {
        if (text.isNotBlank()) copyToClipboard(text)
        setNotesText("")
        setNotesEditable(false)
    }

    private fun deleteNotesNow() {

        hideKeyboard()

        val deletedText = notesUi.notesInput.value     // to, co uživatel právě vidí
        val id = notesContactId

        if (id == 0L) {                                // neznámé číslo, není co ukládat
            if (deletedText.isNotBlank()) copyToClipboard(deletedText)
            notesOriginal = ""
            setNotesText("")
            setNotesEditable(false)
            return
        }

        ContactNotesHelper.saveNotesAsync(applicationContext, id, notesContactSource, "") { ok ->
            if (isFinishing || isDestroyed) return@saveNotesAsync
            if (ok) {
                if (deletedText.isNotBlank()) copyToClipboard(deletedText)
                notesOriginal = ""
                setNotesText("")
                setNotesEditable(false)
            } else {
                toast(R.string.unknown_error_occurred)
            }
        }
    }

    /** Neuložený text z editačního režimu zkopíruje do schránky a režim ukončí. Idempotentní. */
    private fun rescueEditedNotes() {
        if (!notesEditing || notesSaving) return
        val text = notesUi.notesInput.value
        if (text.isNotBlank() && text != notesOriginal) {
            copyToClipboard(text)
            }
        setNotesText(notesOriginal)
        setNotesEditable(false)
    }

    /** Neplatný kontakt nebo konference: žádná poznámka, žádné editování. */
    private fun clearNotes() {
        rescueEditedNotes()
        notesContactId = 0L
        notesContactSource = null
        notesOriginal = ""
        if (notesUi.notesInput.value.isNotEmpty()) setNotesText("")
        if (notesPanel.isVisible()) hideNotes()
    }

    private fun hideNotes() {

        hideKeyboard()

        notesPanel.animate()
            .withEndAction { notesPanel.beInvisible() }
            .setInterpolator(AccelerateDecelerateInterpolator())
            .setDuration(200L)
            .alpha(0f)
            .translationY(notesPanel.height.toFloat())
            .start()

        viewsUnderDialpad.forEach { (view, alpha) ->
            view.run {
                animate().withStartAction { beVisible() }.setInterpolator(OvershootInterpolator()).scaleX(1f).alpha(alpha).duration = 250L
                animate().withStartAction { beVisible() }.setInterpolator(OvershootInterpolator()).scaleY(1f).alpha(alpha).duration = 250L
            }
        }
    }

    private fun showNotes() {
        if (isQPlus()) notesUi.notesInput.verticalScrollbarThumbDrawable?.mutate()?.setTint(getProperPrimaryColor())
        // bez načtené poznámky nejde editovat ani mazat, tlačítka zakážeme
        val canEdit = notesContactId != 0L
        notesUi.notesEdit.apply { isEnabled = canEdit; alpha = if (canEdit) 1f else LOWER_ALPHA }
        notesUi.notesDelete.apply { isEnabled = canEdit; alpha = if (canEdit) 1f else LOWER_ALPHA }
        updateNotesDeleteVisibility()

        notesPanel.apply {
            translationY = height.toFloat()
            alpha = 0f
            animate()
                .withStartAction { beVisible() }
                .setInterpolator(AccelerateDecelerateInterpolator())
                .setDuration(200L)
                .alpha(1f)
                .translationY(0f)
                .start()
        }

        viewsUnderDialpad.clear()
        viewsUnderDialpad.addAll(findVisibleViewsUnderDialpad())
        viewsUnderDialpad.forEach { (view, _) ->
            view.run {
                animate().scaleX(0f).alpha(0f).withEndAction { beGone() }.duration = 250L
                animate().scaleY(0f).alpha(0f).withEndAction { beGone() }.duration = 250L
            }
        }
    }
}
