package dev.thomasbuilds.spectre.scanner

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

internal fun daemonExecutor(name: String): ExecutorService =
  ThreadPoolExecutor(0, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
    Thread(r, name).apply { isDaemon = true }
  }

internal fun CoroutineScope.repeatEvery(
  periodMs: Long,
  context: CoroutineContext = EmptyCoroutineContext,
  action: suspend () -> Unit
): Job =
  launch(context) {
    while (isActive) {
      delay(periodMs)
      action()
    }
  }
