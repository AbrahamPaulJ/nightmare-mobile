package com.abrah.nightmare

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

/**
 * ⭐ The view model's home for the life of the PROCESS, not of one activity.
 *
 * ⚠⚠ Why: every download, render and queue runs in [HarnessViewModel]'s `viewModelScope`. Scoped to the activity, the
 * view model was cleared whenever the activity finished (Back on the last screen, or a swipe from recents), which
 * cancelled a download mid-way (a tester's Wan download, 2026-12-01) and skipped its `finally`, so the download's
 * keep-alive hold was never released. Held here, the jobs live as long as the process, which the foreground keep-alive
 * ([BackendKeepAliveService]) holds up while one runs; the next activity finds the same view model, with its progress.
 *
 * ⚠ Leaving the app still lets the model go ([BackendIdle.exited] / [BackendIdle.hidden]); only the jobs survive.
 * ⚠ Nothing in [HarnessViewModel] may hold an Activity (it holds the Application only), or this would leak it.
 */
object AppViewModels : ViewModelStoreOwner {
    override val viewModelStore: ViewModelStore = ViewModelStore()
}
