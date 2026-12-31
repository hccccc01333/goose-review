package com.gooseassist.roleintel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch

/** Finish one already-created database record after normal service cancellation; never starts capture.
 * Process death/storage failure still need recovery and cannot be promised away by this coroutine. */
fun CoroutineScope.launchFinalJournalWrite(write: suspend ()->Unit): Job = launch(NonCancellable+Dispatchers.IO) {write()}
