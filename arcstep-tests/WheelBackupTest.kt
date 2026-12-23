package app.lawnchair.arcstep

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

fun main() {
    val settings = linkedMapOf<String, Any>(
        "enabled" to false,
        "haptic" to true,
        "pins" to "com.example.phone|org.example.chat",
        "order" to "Общение|Игры|Фото и видео",
        "group:org.example.chat" to "Общение",
        "group:com.example.notes" to "Инструменты",
    )
    fun roundTrip(values: Map<String, *>) = WheelBackup.decode(ByteArrayInputStream(WheelBackup.encode(values)))
    check(roundTrip(settings) == settings)
    check(roundTrip(emptyMap<String, String>()).isEmpty())
    check(roundTrip(mapOf("pins" to "", "order" to "")) == mapOf("pins" to "", "order" to ""))
    check(roundTrip(settings + ("unrelated" to "not exported")) == settings)
    check(roundTrip(mapOf("group:com.uninstalled.app" to "Игры")) ==
        mapOf("group:com.uninstalled.app" to "Игры"))

    // Actual ZIP entry, including Cyrillic settings and another entry afterward.
    val archive = ByteArrayOutputStream()
    ZipOutputStream(archive).use { out ->
        out.putNextEntry(ZipEntry(WheelBackup.ENTRY_NAME))
        out.write(WheelBackup.encode(settings))
        out.putNextEntry(ZipEntry("next.txt"))
        out.write("still readable".toByteArray())
    }
    ZipInputStream(ByteArrayInputStream(archive.toByteArray())).use { zip ->
        check(zip.nextEntry.name == WheelBackup.ENTRY_NAME)
        check(WheelBackup.decode(zip) == settings)
        check(zip.nextEntry.name == "next.txt")
        check(zip.readBytes().decodeToString() == "still readable")
    }
    val invalid = listOf(
        "version=2", "enabled=true", "version=1\nenabled=maybe",
        "version=1\npins=a|b|c", "version=1\npins=a|a",
        "version=1\npins=../bad", "version=1\norder=bogus",
        "version=1\ngroup\\:com.example=bogus",
        "version=1\n" + "a".repeat(WheelBackup.MAX_BYTES),
    )
    invalid.forEach { value ->
        check(runCatching { WheelBackup.decode(ByteArrayInputStream(value.toByteArray())) }.isFailure)
    }
    println("OK: wheel backup round-trip, ZIP isolation, filtering, empty values, 9 malformed/oversize inputs")
}
