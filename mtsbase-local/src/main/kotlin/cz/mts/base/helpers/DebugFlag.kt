package cz.mts.base.helpers

object DebugFlag {
    @Volatile var iSaveDebugMode : Int = 0
    @Volatile var isLastCallOutgoing : Boolean = false
    fun isDebugMode(): Boolean = iSaveDebugMode == 1 //DebugFlag.isDebugMode()
    fun isEasterEggMode(): Boolean = iSaveDebugMode == 2 //DebugFlag.isEasterEggMode()
}
