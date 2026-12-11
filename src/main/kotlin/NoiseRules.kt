import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

enum class RuleKind { NOISE, DANGER, KEEP }

enum class FileCheck { FBM_FOLDER, LEGACY_FBX_MATERIAL, EMPTY_FOLDER_META }

class NoiseRule(
    val id: String,
    val kind: RuleKind,
    val description: String,
    val statuses: Set<ChangeStatus>,
    val paths: List<Regex>,
    val requireAny: List<Regex> = emptyList(),
    val allowed: List<Regex>? = null,
    val allowedAdded: List<Regex> = emptyList(),
    val forbid: List<Regex> = emptyList(),
    val allowReorder: Boolean = false,
    val whitespaceOnly: Boolean = false,
    val check: FileCheck? = null,
) {
    val usesDiff: Boolean
        get() = requireAny.isNotEmpty() || allowed != null || allowedAdded.isNotEmpty() || forbid.isNotEmpty() ||
            allowReorder || whitespaceOnly

    fun matchesPath(path: String): Boolean = paths.any { it.matches(path) }
}

class NoiseRuleSet(val rules: List<NoiseRule>)

class RuleParseException(message: String) : Exception(message)

object NoiseRules {

    const val DEFAULT_RESOURCE = "/unity-noise-rules.json"

    fun loadDefault(): NoiseRuleSet = parse(defaultText())

    fun defaultText(): String =
        NoiseRules::class.java.getResourceAsStream(DEFAULT_RESOURCE)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: throw RuleParseException("Bundled rules $DEFAULT_RESOURCE not found")

    fun load(customPath: String?): NoiseRuleSet {
        if (customPath.isNullOrBlank()) return loadDefault()
        val file = File(customPath)
        if (!file.isFile) throw RuleParseException("Rules file not found: $customPath")
        return parse(file.readText(Charsets.UTF_8))
    }

    fun parse(json: String): NoiseRuleSet {
        val root = try {
            JsonParser.parseString(json)
        } catch (e: Exception) {
            throw RuleParseException("Rules file is not valid JSON: ${e.message}")
        }
        if (!root.isJsonObject) throw RuleParseException("Rules file must be a JSON object with a \"rules\" array")
        val rules = root.asJsonObject.get("rules")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: throw RuleParseException("Rules file has no \"rules\" array")
        return NoiseRuleSet(rules.mapIndexed { index, element -> parseRule(index, element) })
    }

    private fun parseRule(index: Int, element: JsonElement): NoiseRule {
        if (!element.isJsonObject) throw RuleParseException("Rule #${index + 1} is not an object")
        val obj = element.asJsonObject
        val id = obj.string("id") ?: "rule-${index + 1}"

        fun fail(message: String): Nothing = throw RuleParseException("Rule '$id': $message")

        val kind = when (obj.string("kind")?.lowercase() ?: "noise") {
            "noise" -> RuleKind.NOISE
            "danger" -> RuleKind.DANGER
            "keep" -> RuleKind.KEEP
            else -> fail("kind must be noise, danger or keep")
        }
        val statuses = (obj.strings("status") ?: listOf("modified")).map {
            when (it.lowercase()) {
                "modified" -> ChangeStatus.MODIFIED
                "added" -> ChangeStatus.ADDED
                "deleted" -> ChangeStatus.DELETED
                "untracked" -> ChangeStatus.UNTRACKED
                else -> fail("unknown status '$it'")
            }
        }.toSet()
        val paths = obj.strings("paths")?.takeIf { it.isNotEmpty() } ?: fail("needs a non-empty \"paths\" array")
        val check = obj.string("check")?.let {
            when (it) {
                "fbmFolder" -> FileCheck.FBM_FOLDER
                "legacyFbxMaterial" -> FileCheck.LEGACY_FBX_MATERIAL
                "emptyFolderMeta" -> FileCheck.EMPTY_FOLDER_META
                else -> fail("unknown check '$it'")
            }
        }

        fun regexes(key: String): List<Regex>? = obj.strings(key)?.map {
            try {
                Regex(it)
            } catch (e: Exception) {
                fail("bad regex in $key: $it (${e.message})")
            }
        }

        return NoiseRule(
            id = id,
            kind = kind,
            description = obj.string("description") ?: id,
            statuses = statuses,
            paths = paths.map { globToRegex(it) },
            requireAny = regexes("requireAny") ?: emptyList(),
            allowed = regexes("allowed"),
            allowedAdded = regexes("allowedAdded") ?: emptyList(),
            forbid = regexes("forbid") ?: emptyList(),
            allowReorder = obj.bool("allowReorder"),
            whitespaceOnly = obj.bool("whitespaceOnly"),
            check = check,
        )
    }

    fun globToRegex(glob: String): Regex {
        val sb = StringBuilder()
        var i = 0
        var braceDepth = 0
        while (i < glob.length) {
            val c = glob[i]
            when {
                glob.startsWith("**/", i) -> { sb.append("(?:.*/)?"); i += 3; continue }
                glob.startsWith("**", i) -> { sb.append(".*"); i += 2; continue }
                c == '*' -> sb.append("[^/]*")
                c == '?' -> sb.append("[^/]")
                c == '{' -> { sb.append("(?:"); braceDepth++ }
                c == '}' && braceDepth > 0 -> { sb.append(")"); braceDepth-- }
                c == ',' && braceDepth > 0 -> sb.append("|")
                else -> sb.append(Regex.escape(c.toString()))
            }
            i++
        }
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.bool(key: String): Boolean =
        get(key)?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false

    private fun JsonObject.strings(key: String): List<String>? {
        val value = get(key) ?: return null
        return when {
            value.isJsonArray -> (value as JsonArray).map { it.asString }
            value.isJsonPrimitive -> listOf(value.asString)
            else -> null
        }
    }
}
