package horizon.observatory.live

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate

/** Runs refreshes sequentially and retains only the newest pending request while one is in flight. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun <T> Flow<T>.collectCoalescedRefreshRequests(
    refresh: suspend (T) -> Unit
) {
    conflate().collect(refresh)
}
