package cz.mts.phone.dialogs

import android.os.SystemClock
import cz.mts.base.activities.BaseSimpleActivity
import cz.mts.base.extensions.toast
import cz.mts.base.extensions.viewBinding
import cz.mts.base.helpers.DebugFlag
import cz.mts.phone.activities.SimpleActivity
import cz.mts.phone.activities.mtsGlobalAll
import cz.mts.phone.activities.mtsGlobalAll.showMyAlertDialog
import cz.mts.phone.adapters.RecentCallsAdapter
import cz.mts.phone.databinding.DialogShowGroupedCallsBinding
import cz.mts.phone.extensions.getCallLogEntry
import cz.mts.phone.extensions.toRawString
import cz.mts.phone.models.RecentCall

class ShowGroupedCallsDialog(
    private val activity: BaseSimpleActivity,
    recentCalls: List<RecentCall>
) {
    private val binding by activity.viewBinding(DialogShowGroupedCallsBinding::inflate)

    private companion object {
        private const val MIN_INTERVAL_MS = 1_000L

        private var lastRunAt = 0L

        fun tryAcquire(): Boolean {
            val now = SystemClock.elapsedRealtime()
            if (now - lastRunAt < MIN_INTERVAL_MS) return false
            lastRunAt = now
            return true
        }
    }

    init {
        recentCalls.firstOrNull()?.takeIf { tryAcquire() }?.let { headerCall ->
            val simpleActivity = activity as? SimpleActivity ?: return@let

            val contact = mtsGlobalAll.getRecentCallValues(activity, headerCall)

            var adapter: RecentCallsAdapter? = null
            adapter = RecentCallsAdapter(
                compactMode = true,
                activity = simpleActivity,
                recyclerView = binding.selectGroupedCallsList,
                showOverflowMenu = false,
                itemClick = { item ->
                    if (item is RecentCall) {
                        adapter?.getSmsRecord(item.id)?.let { sms ->
                            activity.toast(sms.message)
                        }
                        if (DebugFlag.isDebugMode()) {
                            showMyAlertDialog(
                                activity,
                                item.toRawString()+"\n\n"+getCallLogEntry(activity, item.id, true),
                                "",
                                false,
                                0
                            )
                        }
                        else if (item.type == 6) {
                            activity.toast(getCallLogEntry(activity, item.id, false))
                        }
                    }
                },
                itemDelete = {},
                profileIconClick = {}
            ).apply {
                binding.selectGroupedCallsList.adapter = this
                updateItems(recentCalls)
            }

            mtsGlobalAll.mtsCallShowDialog(activity, false, true, viewX = binding.root, recent = headerCall, contact)
        }
    }
}
