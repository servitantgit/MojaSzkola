package pl.mojaszkola.app.protocol

import java.io.IOException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * Performs the five lightweight, read-only Synergia module requests that have
 * been observed to activate the separate Librus mailbox session.
 *
 * It intentionally does not parse module payloads or write module caches. The
 * real inbox API response remains the only proof that mailbox access works.
 */
internal class LibrusMailboxAccessBootstrapper(
    private val requestFactory: ProtocolRequestFactory,
    private val executor: LibrusAuthenticationExecutor,
    private val currentDate: () -> LocalDate = LocalDate::now
) {
    fun run(): Boolean {
        val weekStart = currentDate()
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .toString()
        val requests = listOf(
            { requestFactory.create("me") },
            { requestFactory.create("class") },
            { requestFactory.create("timetables", queryParameters = mapOf("weekStart" to weekStart)) },
            { requestFactory.create("grades-standard") },
            { requestFactory.create("homework-assignments") }
        )
        var allResponded = true
        requests.forEach { createRequest ->
            val response = try {
                executor.execute(createRequest())
            } catch (_: IOException) {
                allResponded = false
                null
            } catch (_: CatalogValidationException) {
                allResponded = false
                null
            } catch (_: Exception) {
                allResponded = false
                null
            }
            if (response == null ||
                response.statusCode !in 200..299 ||
                response.contentType?.substringBefore(';')?.trim()
                    ?.equals("application/json", ignoreCase = true) != true
            ) {
                allResponded = false
            }
        }
        return allResponded
    }
}
