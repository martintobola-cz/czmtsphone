package cz.mts.base.helpers

object DebugFlag {
    @Volatile var iSaveDebugMode : Int = 0
    @Volatile var isLastCallOutgoing : Boolean = false
}
