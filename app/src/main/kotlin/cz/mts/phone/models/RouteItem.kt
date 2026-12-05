package cz.mts.phone.models

import android.media.AudioDeviceInfo
import cz.mts.phone.helpers.AudioOutputRoutingHelper

data class RouteItem(
    val label: String,
    val icon: String,
    val type: AudioOutputRoutingHelper.RouteType,
    val device: AudioDeviceInfo? = null
    )
