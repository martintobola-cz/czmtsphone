package cz.mts.phone.helpers


object RecentsQueryLimits {

    private const val QUERY_RECENT_FAST_FIRST_LIMIT = 5 //pouze pro observer
    private const val QUERY_RECENT_CHUNK_LIMIT = 33 //pro vyčítání
    @Volatile private var bFullRefreshIsNeeded = false
    @Volatile private var bIsPreview = false

    public var recentcount = 0

    private val clearGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    fun getClearGeneration(): Int = clearGeneration.get()
    fun markCallLogCleared() { clearGeneration.incrementAndGet() }

    fun getFastLimit() : Int { return QUERY_RECENT_FAST_FIRST_LIMIT}
    fun getChunkLimit() : Int { return QUERY_RECENT_CHUNK_LIMIT}

    fun getRefreshState() : Boolean { return bFullRefreshIsNeeded}
    fun setRefreshState(bState : Boolean) { bFullRefreshIsNeeded = bState}

    fun getPreviewState() : Boolean { return bIsPreview}
    fun setPreviewState(bState : Boolean) { bIsPreview = bState}
}
