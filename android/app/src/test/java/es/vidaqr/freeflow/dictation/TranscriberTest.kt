package es.vidaqr.freeflow.dictation

import es.vidaqr.freeflow.core.ModelOptions
import es.vidaqr.freeflow.groq.Cooldowns
import es.vidaqr.freeflow.groq.GroqException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class TranscriberTest {
    private val v3 = ModelOptions.STT_MODELS[0]
    private val turbo = ModelOptions.STT_MODELS[1]
    private var now = 0L
    private val calls = mutableListOf<String>()

    @Before fun setUp() {
        Cooldowns.clear()
        Cooldowns.clock = { now }
    }

    private fun run(primary: String = v3, stt: (String) -> String) =
        Transcriber(primary) { calls += it; stt(it) }.transcribe()

    @Test fun usesTheChosenModel() {
        assertEquals("hello", run(turbo) { "hello" })
        assertEquals(listOf(turbo), calls)
    }

    @Test fun rateLimitMovesToTheOtherModelAndRemembersIt() {
        val limited: (String) -> String = { if (it == v3) throw GroqException(429, "limit", 60.0) else "hello" }
        assertEquals("hello", run(stt = limited))
        assertEquals(listOf(v3, turbo), calls)
        calls.clear()
        run(stt = limited)
        assertEquals(listOf(turbo), calls)
        now += 61_000
        calls.clear()
        run { "hello" }
        assertEquals(listOf(v3), calls)
    }

    @Test fun bothLimitedFailsWithoutLooping() {
        assertThrows(GroqException::class.java) { run { throw GroqException(429, "limit", 60.0) } }
        assertEquals(listOf(v3, turbo), calls)
        calls.clear()
        assertThrows(GroqException::class.java) { run { throw GroqException(429, "limit", 60.0) } }
        assertEquals(listOf(v3), calls)
    }

    @Test fun serverErrorAndRetiredModelMoveToTheOtherModel() {
        for (status in listOf(404, 500, 503)) {
            calls.clear()
            assertEquals("hello", run { if (it == v3) throw GroqException(status, "x") else "hello" })
            assertEquals(listOf(v3, turbo), calls)
        }
    }

    @Test fun badKeyAndTooLongAreNotRepeated() {
        for (status in listOf(401, 413)) {
            calls.clear()
            assertThrows(GroqException::class.java) { run { throw GroqException(status, "x") } }
            assertEquals(listOf(v3), calls)
        }
    }

    @Test fun droppedConnectionRepeatsTheSameModelOnce() {
        var n = 0
        assertEquals("hello", run { if (n++ == 0) throw IOException("unexpected end of stream") else "hello" })
        assertEquals(listOf(v3, v3), calls)
        calls.clear()
        assertThrows(IOException::class.java) { run { throw IOException("reset") } }
        assertEquals(listOf(v3, v3), calls)
    }

    @Test fun timeoutAndMissingNetworkAreNotRepeated() {
        assertThrows(SocketTimeoutException::class.java) { run { throw SocketTimeoutException() } }
        assertThrows(UnknownHostException::class.java) { run { throw UnknownHostException() } }
        assertEquals(listOf(v3, v3), calls)
    }
}
