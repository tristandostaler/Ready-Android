package com.example.notifications

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.repository.FieldsteadRepository
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Keeps library downloads and indexing going after the user leaves the app. Android stops a worker after ten minutes and
 * starts it again a little later: the queue goes on from where it stopped, so large archives arrive in several runs.
 */
class LibraryWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = try {
        if (FieldsteadRepository.get(applicationContext).library.work()) Result.success() else Result.retry()
    } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.retry() }

    companion object {
        /** [online]: the queue has downloads, so it waits for a connection. */
        fun enqueue(context: Context, online: Boolean) {
            val request = OneTimeWorkRequestBuilder<LibraryWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (online) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS).build()
            // Added to a run that is about to end, so that a download started at its last moment is not forgotten.
            WorkManager.getInstance(context).enqueueUniqueWork(if (online) "library_downloads" else "library_index", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
