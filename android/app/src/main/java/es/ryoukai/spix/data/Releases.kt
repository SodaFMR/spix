package es.ryoukai.spix.data

import es.ryoukai.spix.core.Version
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** The versions published on GitHub. Asked only when the person taps the row in Settings. */
object Releases {
    const val LATEST = "https://github.com/SodaFMR/spix/releases/latest"

    /** That address redirects to the page of the latest version, whose name is in the new address. Blocks. */
    fun latest(): Version {
        val conn = URL(LATEST).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "HEAD"
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 6_000
            conn.readTimeout = 8_000
            conn.setRequestProperty("User-Agent", "Spix") // Android's own has the model of the phone
            conn.setRequestProperty("Connection", "close")
            conn.responseCode
            return Version.parse(conn.getHeaderField("Location").orEmpty().substringAfterLast('/')) ?: throw IOException("No version")
        } finally {
            conn.disconnect()
        }
    }
}
