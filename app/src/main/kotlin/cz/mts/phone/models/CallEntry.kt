package cz.mts.phone.models

data class CallEntry(
    val id: String,
    val emoji: String = "",
    val isSpam : Boolean = false,
    val spamCheckSource : Int = 0,
    val notificationDone : Int = 0,
    val simSlot: Int = 0,   // 0 = neznámo / single SIM, 1 = SIM1, 2 = SIM2
    val simColor: Int = 0,      // barva SIM karty
    val simIndexId: Int = 0,     // index
    val subscriptionId: Int = -2, //subscriptionId
    val cnapName : String = "",   //caller-id přes Call.Details
    val spamCheck : Boolean = false,  // spamcheck je pro tento hovor aktivní (příchozí + bSpamChecking), určuje rozložení řádků na displeji
    val verificationStatus : Int = 0, // STIR/SHAKEN Call.Details.callerNumberVerificationStatus (API 30+), zatím se nepoužívá
    val ringStartMs: Long = 0L,  // elapsedRealtime při začátku vyzvánění, 0 = neznámo
    val ringEndMs: Long = 0L,   // elapsedRealtime při opuštění RINGING, 0 = ještě zvoní
    val answeredMs: Long = 0L,  // elapsedRealtime při prvním přechodu do ACTIVE, 0 = hovor nebyl nikdy spojen
    val callContact: CallContact? = null   // výsledek getCallContact, null = ještě nenalezen
)