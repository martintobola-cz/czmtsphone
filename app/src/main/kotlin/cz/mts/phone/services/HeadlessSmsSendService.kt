package cz.mts.phone.services

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Placeholder: handles RESPOND_VIA_MESSAGE (quick reply SMS when declining a call). Does nothing yet.
 */
class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // TODO: send the SMS from intent.data and intent.getStringExtra(Intent.EXTRA_TEXT)
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
