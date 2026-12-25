package sa.ahmed.avalon

internal enum class ElmResponseStatus {
    OK,
    UNKNOWN_COMMAND,
    PROMPT,
    NO_DATA,
    UNABLE_TO_CONNECT,
    BUS_INIT,
    BUS_INIT_ERROR,
    CAN_ERROR,
    BUFFER_FULL,
    STOPPED,
    SEARCHING,
    POSITIVE_RESPONSE,
    OTHER
}

internal object ElmResponseParser {
    fun classify(raw: String): ElmResponseStatus {
        val response = raw.uppercase()
        return when {
            "UNABLE TO CONNECT" in response -> ElmResponseStatus.UNABLE_TO_CONNECT
            "BUS INIT: ERROR" in response -> ElmResponseStatus.BUS_INIT_ERROR
            "BUS INIT" in response -> ElmResponseStatus.BUS_INIT
            "CAN ERROR" in response || "BUS ERROR" in response -> ElmResponseStatus.CAN_ERROR
            "BUFFER FULL" in response -> ElmResponseStatus.BUFFER_FULL
            "NO DATA" in response -> ElmResponseStatus.NO_DATA
            "STOPPED" in response -> ElmResponseStatus.STOPPED
            "SEARCHING" in response -> ElmResponseStatus.SEARCHING
            '>' in response -> ElmResponseStatus.PROMPT
            response.trim() == "?" -> ElmResponseStatus.UNKNOWN_COMMAND
            response.contains("OK") -> ElmResponseStatus.OK
            response.contains("41") || response.contains("43") ||
                response.contains("47") || response.contains("4A") ||
                response.contains("59") -> ElmResponseStatus.POSITIVE_RESPONSE
            else -> ElmResponseStatus.OTHER
        }
    }

    fun responseBytes(raw: String, marker: String, count: Int): List<Int>? {
        if (isElmFailure(raw) || count < 1) return null
        val compact = raw.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
        val start = compact.indexOf(marker.uppercase())
        if (start < 0) return null
        val dataStart = start + marker.length
        if (compact.length < dataStart + count * 2) return null
        return try {
            (0 until count).map { offset ->
                compact.substring(dataStart + offset * 2, dataStart + offset * 2 + 2).toInt(16)
            }
        } catch (_: NumberFormatException) {
            null
        }
    }

    fun supportedPids(raw: String, basePid: Int): Set<Int>? {
        val marker = "41" + basePid.toString(16).uppercase().padStart(2, '0')
        val bytes = responseBytes(raw, marker, 4) ?: return null
        return buildSet {
            for (bit in 0 until 32) {
                if ((bytes[bit / 8] and (1 shl (7 - bit % 8))) != 0) {
                    add(basePid + bit + 1)
                }
            }
        }
    }

    fun isElmFailure(raw: String): Boolean = when (classify(raw)) {
        ElmResponseStatus.NO_DATA,
        ElmResponseStatus.UNABLE_TO_CONNECT,
        ElmResponseStatus.BUS_INIT,
        ElmResponseStatus.BUS_INIT_ERROR,
        ElmResponseStatus.CAN_ERROR,
        ElmResponseStatus.BUFFER_FULL,
        ElmResponseStatus.STOPPED,
        ElmResponseStatus.SEARCHING,
        ElmResponseStatus.UNKNOWN_COMMAND -> true
        else -> false
    }
}

internal data class KnownEcuTarget(
    val id: String,
    val nameAr: String,
    val txHeader: String,
    val rxHeader: String,
    val readCommand: String
)

internal object ToyotaAvalon2015Targets {
    val userProvidedAddresses = listOf(
        KnownEcuTarget("ABS_VSC", "ABS / VSC", "7B0", "7B8", "1902FF"),
        KnownEcuTarget("SRS_AIRBAG", "الوسائد الهوائية", "780", "788", "1902FF"),
        KnownEcuTarget("AC_SYSTEM", "نظام التكييف", "7C4", "7CC", "1902FF")
    )
}
