package cz.mts.base

import android.app.Application
import cz.mts.base.extensions.checkUseEnglish
import cz.mts.base.helpers.PhoneNumberHelper

open class MTsApp : Application() {

    override fun onCreate() {
        super.onCreate()
        PhoneNumberHelper.init(this)
        checkUseEnglish()
    }
}
