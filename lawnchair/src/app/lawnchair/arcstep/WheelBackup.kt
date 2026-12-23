package app.lawnchair.arcstep

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Properties

/** Versioned, bounded backup of only Arcstep's user-configurable wheel settings. */
object WheelBackup {
    const val PREFS_NAME = "arcstep_wheel"
    const val ENTRY_NAME = "arcstep-wheel.properties"
    const val MAX_BYTES = 512 * 1024
    private const val VERSION = "version"
    private val packageName = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*")

    private fun validPackage(value: String) = value.length <= 255 && packageName.matches(value)

    fun encode(settings: Map<String, *>): ByteArray {
        val props = Properties()
        props.setProperty(VERSION, "1")
        settings.forEach { (key, value) ->
            when {
                key == "enabled" || key == "haptic" -> if (value is Boolean) {
                    props.setProperty(key, value.toString())
                }
                key == "pins" || key == "order" || key.startsWith("group:") -> if (value is String) {
                    props.setProperty(key, value)
                }
            }
        }
        val bytes = ByteArrayOutputStream().also { props.store(it, null) }.toByteArray()
        require(bytes.size <= MAX_BYTES) { "Arcstep settings exceed backup size limit" }
        // Do not write a backup that the reader would reject.
        decode(ByteArrayInputStream(bytes))
        return bytes
    }

    fun decode(input: InputStream): Map<String, Any> {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(bytes.size() + count <= MAX_BYTES) { "Arcstep backup exceeds size limit" }
            bytes.write(buffer, 0, count)
        }
        val props = Properties().apply { load(ByteArrayInputStream(bytes.toByteArray())) }
        require(props.getProperty(VERSION) == "1") { "Unsupported Arcstep backup version" }
        val result = linkedMapOf<String, Any>()
        props.stringPropertyNames().forEach { key ->
            val value = props.getProperty(key)
            when {
                key == "enabled" || key == "haptic" -> {
                    require(value == "true" || value == "false") { "Invalid boolean wheel preference" }
                    result[key] = value == "true"
                }
                key == "pins" -> {
                    val packages = if (value.isEmpty()) emptyList() else value.split("|")
                    require(packages.size <= 2 && packages.distinct().size == packages.size &&
                        packages.all(::validPackage)) { "Invalid wheel pins" }
                    result[key] = value
                }
                key == "order" -> {
                    val names = if (value.isEmpty()) emptyList() else value.split("|")
                    require(names.distinct().size == names.size && names.all { it in Groups.stock }) {
                        "Invalid wheel category order"
                    }
                    result[key] = value
                }
                key.startsWith("group:") -> {
                    require(validPackage(key.removePrefix("group:")) && value in Groups.stock) {
                        "Invalid manual wheel category"
                    }
                    result[key] = value
                }
            }
        }
        return result
    }
}
