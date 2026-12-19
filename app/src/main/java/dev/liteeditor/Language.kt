package dev.liteeditor

/** Jenis tokenizer yang dipakai sebuah bahasa. */
enum class Kind { PLAIN, GENERIC, MARKUP, MARKDOWN }

/**
 * Definisi ringkas sebuah bahasa: kata kunci, komentar, string, dsb.
 * Semua pewarnaan dan pemeriksaan kode diturunkan dari data ini.
 */
class Language(
    val name: String,
    val extensions: List<String>,
    val kind: Kind = Kind.GENERIC,
    keywords: String = "",
    types: String = "",
    val lineComments: List<String> = emptyList(),
    val blockStart: String? = null,
    val blockEnd: String? = null,
    val quotes: String = "\"'",
    val tripleQuotes: Boolean = false,
    val backtick: Boolean = false,
    val annotationPrefix: Char = '\u0000',
    val ignoreCase: Boolean = false,
    val capsAreTypes: Boolean = false,
    val identExtra: String = "",
    val multilineStrings: Boolean = false,
    val flagUnterminated: Boolean = true,
    val regexLiterals: Boolean = false,
    val checkBrackets: Boolean = true,
) {
    val keywordSet: HashSet<String> = words(keywords)
    val typeSet: HashSet<String> = words(types)

    val isPython: Boolean get() = name == "Python"

    override fun toString(): String = name

    private fun words(s: String): HashSet<String> {
        val set = HashSet<String>()
        for (w in s.split(' ', '\n', '\t')) if (w.isNotEmpty()) set.add(if (ignoreCase) w.lowercase() else w)
        return set
    }
}

object Languages {

    private const val C_KEYWORDS =
        "auto break case char const continue default do double else enum extern float for goto if inline int " +
            "long register restrict return short signed sizeof static struct switch typedef union unsigned void " +
            "volatile while NULL true false"

    private const val JS_KEYWORDS =
        "async await break case catch class const continue debugger default delete do else export extends " +
            "false finally for function if import in instanceof let new null of return static super switch " +
            "this throw true try typeof undefined var void while with yield"

    val plain = Language("Teks Biasa", listOf("txt", "log", "text", "cfg", "conf", "ini"), Kind.PLAIN)

    val all: List<Language> = listOf(
        plain,
        Language(
            "Kotlin", listOf("kt", "kts"),
            keywords = "abstract annotation as break by catch class companion const constructor continue " +
                "crossinline data do else enum external false final finally for fun get if import in infix init " +
                "inline inner interface internal is lateinit noinline null object open operator out override " +
                "package private protected public reified return sealed set super suspend this throw true try " +
                "typealias val var vararg when where while",
            types = "Int Long Short Byte Float Double Boolean Char String Unit Any Nothing Array List Map Set " +
                "MutableList MutableMap MutableSet Pair Triple",
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            tripleQuotes = true, annotationPrefix = '@', capsAreTypes = true,
        ),
        Language(
            "Java", listOf("java"),
            keywords = "abstract assert boolean break byte case catch char class const continue default do " +
                "double else enum extends final finally float for goto if implements import instanceof int " +
                "interface long native new package private protected public return short static strictfp super " +
                "switch synchronized this throw throws transient try void volatile while true false null var record",
            types = "String Integer Long Double Float Boolean Object List Map Set ArrayList HashMap Optional",
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            annotationPrefix = '@', capsAreTypes = true,
        ),
        Language(
            "Python", listOf("py", "pyw"),
            keywords = "False None True and as assert async await break class continue def del elif else " +
                "except finally for from global if import in is lambda nonlocal not or pass raise return try " +
                "while with yield match case",
            types = "int str float bool list dict set tuple bytes object self cls print len range",
            lineComments = listOf("#"), tripleQuotes = true, annotationPrefix = '@', capsAreTypes = true,
        ),
        Language(
            "JavaScript", listOf("js", "mjs", "cjs", "jsx"),
            keywords = JS_KEYWORDS,
            types = "Array Object String Number Boolean Map Set Promise Date Math JSON console window document",
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            backtick = true, capsAreTypes = true, regexLiterals = true,
        ),
        Language(
            "TypeScript", listOf("ts", "tsx"),
            keywords = "$JS_KEYWORDS abstract as declare enum implements interface keyof namespace private " +
                "protected public readonly type unknown never any is override satisfies",
            types = "Array Object String Number Boolean Map Set Promise Date Math JSON console window document " +
                "string number boolean void",
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            backtick = true, capsAreTypes = true, regexLiterals = true, annotationPrefix = '@',
        ),
        Language(
            "C", listOf("c", "h"),
            keywords = C_KEYWORDS,
            types = "size_t FILE bool uint8_t uint16_t uint32_t uint64_t int8_t int16_t int32_t int64_t",
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/", annotationPrefix = '#',
        ),
        Language(
            "C++", listOf("cpp", "cc", "cxx", "hpp", "hh", "hxx"),
            keywords = "$C_KEYWORDS alignas catch class constexpr const_cast decltype delete dynamic_cast " +
                "explicit export final friend mutable namespace new noexcept nullptr operator override private " +
                "protected public reinterpret_cast static_assert static_cast template this throw try typeid " +
                "typename using virtual",
            types = "string vector map set unique_ptr shared_ptr cout cin endl std size_t",
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            annotationPrefix = '#', capsAreTypes = true,
        ),
        Language(
            "C#", listOf("cs"),
            keywords = "abstract as base bool break byte case catch char checked class const continue decimal " +
                "default delegate do double else enum event explicit extern false finally fixed float for foreach " +
                "goto if implicit in int interface internal is lock long namespace new null object operator out " +
                "override params private protected public readonly ref return sbyte sealed short sizeof " +
                "stackalloc static string struct switch this throw true try typeof uint ulong unchecked unsafe " +
                "ushort using var virtual void volatile while async await record",
            types = "String List Dictionary Task Console Math",
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/", capsAreTypes = true,
        ),
        Language(
            "Go", listOf("go"),
            keywords = "break case chan const continue default defer else fallthrough for func go goto if " +
                "import interface map package range return select struct switch type var true false nil iota",
            types = "int int8 int16 int32 int64 uint uint8 uint16 uint32 uint64 float32 float64 string bool " +
                "byte rune error any",
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/", backtick = true,
        ),
        Language(
            "Rust", listOf("rs"),
            keywords = "as async await break const continue crate dyn else enum extern false fn for if impl " +
                "in let loop match mod move mut pub ref return self Self static struct super trait true type " +
                "unsafe use where while",
            types = "i8 i16 i32 i64 i128 isize u8 u16 u32 u64 u128 usize f32 f64 bool char str String Vec " +
                "Option Result Box",
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            quotes = "\"", annotationPrefix = '#', capsAreTypes = true,
        ),
        Language(
            "PHP", listOf("php"),
            keywords = "abstract and array as break callable case catch class clone const continue declare " +
                "default do echo else elseif empty enddeclare endfor endforeach endif endswitch endwhile " +
                "extends final finally fn for foreach function global goto if implements include include_once " +
                "instanceof insteadof interface isset list match namespace new null or print private protected " +
                "public readonly require require_once return static switch throw trait true false try unset " +
                "use var while xor yield",
            types = "int float string bool array object self parent",
            lineComments = listOf("//", "#"), blockStart = "/*", blockEnd = "*/",
            annotationPrefix = '$', capsAreTypes = true,
        ),
        Language(
            "Ruby", listOf("rb"),
            keywords = "alias and begin break case class def do else elsif end ensure false for if in module " +
                "next nil not or redo rescue retry return self super then true undef unless until when while yield",
            types = "puts print require require_relative attr_accessor attr_reader attr_writer Array Hash String Integer",
            lineComments = listOf("#"), checkBrackets = true,
        ),
        Language(
            "Swift", listOf("swift"),
            keywords = "as associatedtype break case catch class continue default defer deinit do else enum " +
                "extension fallthrough false fileprivate for func guard if import in init inout internal is let " +
                "nil open operator private protocol public repeat rethrows return self Self static struct " +
                "subscript super switch throw throws true try typealias var where while async await actor",
            types = "Int Double Float Bool String Array Dictionary Set Optional Any AnyObject Void",
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            tripleQuotes = true, annotationPrefix = '@', capsAreTypes = true,
        ),
        Language(
            "Dart", listOf("dart"),
            keywords = "abstract as assert async await break case catch class const continue covariant default " +
                "deferred do dynamic else enum export extends extension external factory false final finally " +
                "for Function get hide if implements import in interface is late library mixin new null on " +
                "operator part required rethrow return set show static super switch sync this throw true try " +
                "typedef var void while with yield",
            types = "int double num String bool List Map Set Future Stream Object",
            lineComments = listOf("//"), blockStart = "/*", blockEnd = "*/",
            tripleQuotes = true, annotationPrefix = '@', capsAreTypes = true,
        ),
        Language(
            "Lua", listOf("lua"),
            keywords = "and break do else elseif end false for function goto if in local nil not or repeat " +
                "return then true until while",
            types = "print pairs ipairs table string math os io require self",
            lineComments = listOf("--"), blockStart = "--[[", blockEnd = "]]",
        ),
        Language(
            "SQL", listOf("sql"),
            keywords = "select from where insert into values update set delete create table alter drop index " +
                "view join inner left right outer full cross on group by order having limit offset union all " +
                "distinct as and or not null is in like between exists case when then else end primary key " +
                "foreign references default check unique constraint begin commit rollback truncate with asc desc",
            types = "int integer bigint smallint varchar char text date datetime timestamp boolean float " +
                "double decimal numeric blob",
            lineComments = listOf("--"), blockStart = "/*", blockEnd = "*/",
            backtick = true, ignoreCase = true, multilineStrings = true,
        ),
        Language(
            "Shell", listOf("sh", "bash", "zsh"),
            keywords = "if then else elif fi case esac for select while until do done in function time " +
                "coproc return exit break continue local export readonly declare unset shift source alias " +
                "echo cd test",
            lineComments = listOf("#"), backtick = true, annotationPrefix = '$',
            multilineStrings = true, identExtra = "-", checkBrackets = false,
        ),
        Language(
            "HTML", listOf("html", "htm", "xhtml"), Kind.MARKUP,
        ),
        Language(
            "XML", listOf("xml", "svg", "xsd", "xsl", "plist", "gradle.xml"), Kind.MARKUP,
        ),
        Language(
            "CSS", listOf("css"),
            keywords = "color background margin padding border display position width height font font-size " +
                "font-family font-weight flex align-items justify-content top left right bottom z-index " +
                "overflow opacity transition transform content cursor none auto block inline absolute " +
                "relative fixed static important inherit initial",
            blockStart = "/*", blockEnd = "*/", annotationPrefix = '#', identExtra = "-",
        ),
        Language(
            "JSON", listOf("json", "geojson", "jsonc"),
            keywords = "true false null", quotes = "\"", checkBrackets = false,
        ),
        Language(
            "YAML", listOf("yml", "yaml"),
            keywords = "true false null yes no on off",
            lineComments = listOf("#"), flagUnterminated = false, identExtra = "-", checkBrackets = false,
        ),
        Language(
            "Markdown", listOf("md", "markdown"), Kind.MARKDOWN,
        ),
    )

    fun byName(name: String): Language = all.firstOrNull { it.name == name } ?: plain

    /** Mencari bahasa dari nama file; jika tidak dikenal, kembalikan Teks Biasa. */
    fun forFileName(fileName: String?): Language {
        if (fileName.isNullOrBlank()) return plain
        val lower = fileName.lowercase()
        val ext = lower.substringAfterLast('.', "")
        if (ext.isEmpty()) return plain
        return all.firstOrNull { lang -> lang.extensions.any { it == ext } } ?: plain
    }
}
