package app.semplice.player

import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.semplice.player.data.FontPrefetch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class DeferredWorkDeviceTest {
    @Test fun launcherAndLoadingScreenIconResolvesOnThisAndroidVersion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertNotNull(context.getDrawable(R.mipmap.gram_light))
    }

    /** Run this class alone with -e coldWork true to check startup before any activity asks for work. */
    @Test fun backgroundJobsStartOnDemandAndOldFontJobsStayOffline() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        if (InstrumentationRegistry.getArguments().getString("coldWork") == "true") {
            assertFalse(WorkManager.isInitialized())
        }
        val scheduler = WorkManager.getInstance(context)
        assertSame(scheduler, WorkManager.getInstance(context.applicationContext))
        // A legacy job lacks the user_requested flag, so it must complete without fetching anything.
        val old = OneTimeWorkRequestBuilder<FontPrefetch>().build()
        try {
            scheduler.enqueue(old).result.get(60, TimeUnit.SECONDS)
            val result = withTimeout(90_000) {
                scheduler.getWorkInfoByIdFlow(old.id).first { it?.state?.isFinished == true }
            }
            assertEquals(WorkInfo.State.SUCCEEDED, result?.state)
            assertTrue(result?.outputData?.keyValueMap?.isEmpty() == true)
        } finally {
            scheduler.cancelWorkById(old.id)
        }
    }
}
