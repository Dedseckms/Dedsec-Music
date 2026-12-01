package ru.dedseckms.music.data

import java.io.IOException
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class UploadBusyTest {
    @Test fun onlyExplicitBusyResponsesHaveBoundedAutomaticRetries() {
        assertTrue(retryBusyUpload(UploadBusy(), 0))
        assertTrue(retryBusyUpload(UploadBusy(), 4))
        assertFalse(retryBusyUpload(UploadBusy(), 5))
        assertFalse(retryBusyUpload(IOException("timeout after publication"), 0))
        assertFalse(retryBusyUpload(UploadRejected("unavailable"), 0))
    }
    @Test fun busyIsDistinctAndAmbiguousServerFailuresAreNotRetried() {
        for (status in listOf(429, 503, 507, 409)) {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody("{\"token\":\"native-test-token\"}"))
                server.enqueue(MockResponse().setResponseCode(status))
                val api = ProfileApi(Credentials(server.url("/").toString(), "fixture", "test"), allowLocalHttpForTests = true)
                val error = assertThrows(UploadRejected::class.java) {
                    api.upload("test.mp3", 3, { byteArrayOf(1,2,3).inputStream() }) { _, _ -> }
                }
                assertEquals(status == 429, error is UploadBusy)
                assertEquals(2, server.requestCount)
            }
        }
    }
}
