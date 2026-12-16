package cz.mts.phone.helpers

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import cz.mts.base.helpers.isSPlus
import cz.mts.phone.extensions.areMultipleSIMsAvailable
import cz.mts.phone.extensions.getAvailableSIMCardLabels
import cz.mts.phone.helpers.SimCache.FALLBACK_TTL_MS
import cz.mts.phone.models.SIMAccount
import java.util.concurrent.ConcurrentHashMap

/**
 * Cache SIM karet pro celý proces (sdílí ji seznam konverzací i vlákno).
 *
 * - SIM karty, jejich štítky a barvy se počítají jednou; zneplatní je změna předplatných
 *   (OnSubscriptionsChangedListener) nebo ruční [invalidate] (např. po změně barev v nastavení).
 * - Pokud se listener nepodaří zaregistrovat, platí cache jen [FALLBACK_TTL_MS].
 * - Prázdný výsledek (typicky chybí READ_PHONE_STATE) se neukládá, aby se po udělení
 *   oprávnění zjistily SIM znovu.
 * - Pamatuje si i SIM poslední zprávy vlákna podle dvojice (threadId, date).
 */
object SimCache {

    private const val FALLBACK_TTL_MS = 60_000L

    private class Snapshot(
        val multiple: Boolean,
        val accounts: List<SIMAccount>,
        val bySubscriptionId: Map<Int, SIMAccount>,
        val byHandleId: Map<String, SIMAccount>,
        val createdAt: Long,
    )

    private data class ThreadSim(val date: Int, val subscriptionId: Int)

    @Volatile
    private var snapshot: Snapshot? = null

    @Volatile
    private var listenerRegistered = false

    @Volatile
    private var listenerRequested = false

    // silná reference, aby listener nezanikl
    private var listener: SubscriptionManager.OnSubscriptionsChangedListener? = null

    private val threadSims = ConcurrentHashMap<Long, ThreadSim>()

    private val lock = Any()

    fun areMultipleSIMsAvailable(context: Context): Boolean = current(context).multiple

    fun getSimAccounts(context: Context): List<SIMAccount> = current(context).accounts

    /** Prázdná mapa, pokud není víc SIM (stejně jako dřív v adaptérech). */
    fun getSimsBySubscriptionId(context: Context): Map<Int, SIMAccount> =
        current(context).bySubscriptionId

    /**
     * Pro recent calls: max. 2 SIM seřazené podle indexid, klíč je PhoneAccountHandle.id
     * (to je v Calls.PHONE_ACCOUNT_ID). Na rozdíl od [getSimsBySubscriptionId] se plní
     * i při jediné SIM, protože recent potřebuje SIM i kvůli vlajkám a ISO země.
     */
    fun getSimsByHandleId(context: Context): Map<String, SIMAccount> =
        current(context).byHandleId

    /** Zahodí SIM karty, barvy i štítky; příští použití je spočítá znovu. */
    fun invalidate() {
        snapshot = null
    }

    /**
     * SIM poslední zprávy vlákna. [loader] (dotazy do provideru) se zavolá jen když pro vlákno
     * ještě nic nemáme nebo se změnilo datum poslední zprávy.
     * ID historických zpráv se při změně SIM nemění, proto se tahle část neruší v [invalidate].
     */
    fun getThreadSubscriptionId(threadId: Long, date: Int, loader: () -> Int): Int {
        val cached = threadSims[threadId]
        if (cached != null && cached.date == date) return cached.subscriptionId

        val subscriptionId = loader()
        threadSims[threadId] = ThreadSim(date, subscriptionId)
        return subscriptionId
    }

    // ---------------------------------------------------------------------------------------

    private fun isFresh(s: Snapshot): Boolean =
        listenerRegistered || System.currentTimeMillis() - s.createdAt < FALLBACK_TTL_MS

    private fun current(context: Context): Snapshot {
        snapshot?.let { if (isFresh(it)) return it }

        synchronized(lock) {
            snapshot?.let { if (isFresh(it)) return it }

            registerListenerIfNeeded(context.applicationContext)

            val accounts = try {
                context.getAvailableSIMCardLabels()
            } catch (_: Exception) {
                emptyList()
            }
            val multiple = try {
                context.areMultipleSIMsAvailable()
            } catch (_: Exception) {
                false
            }

            val result = Snapshot(
                multiple = multiple,
                accounts = accounts,
                bySubscriptionId = if (multiple) accounts.associateBy { it.subscriptionId } else emptyMap(),
                byHandleId = accounts.sortedBy { it.indexid }.take(2).associateBy { it.handle.id },
                createdAt = System.currentTimeMillis()
            )

            // prázdné (např. bez oprávnění) se neukládá
            if (accounts.isNotEmpty()) {
                snapshot = result
            }
            return result
        }
    }

    @Suppress("DEPRECATION")
    private fun registerListenerIfNeeded(app: Context) {
        if (listenerRequested) return
        listenerRequested = true

        // listener se vytváří a registruje na hlavním vlákně (u API < 29 vyžaduje Looper)
        Handler(Looper.getMainLooper()).post {
            try {
                val subscriptionManager =
                    app.getSystemService(SubscriptionManager::class.java) ?: return@post
                val newListener = object : SubscriptionManager.OnSubscriptionsChangedListener() {
                    override fun onSubscriptionsChanged() {
                        invalidate()
                    }
                }
                // varianta s Executorem je veřejné API až od Androidu 12 (API 31)
                if (isSPlus()) {
                    subscriptionManager.addOnSubscriptionsChangedListener(
                        ContextCompat.getMainExecutor(app),
                        newListener
                    )
                } else {
                    subscriptionManager.addOnSubscriptionsChangedListener(newListener)
                }
                listener = newListener
                listenerRegistered = true
            } catch (_: Throwable) {
                // zůstane TTL (Throwable kvůli NoSuchMethodError, což je Error, ne Exception)
            }
        }
    }
}
