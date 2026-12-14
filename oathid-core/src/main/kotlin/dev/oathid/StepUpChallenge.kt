package dev.oathid

/**
 * The step-up challenge of RFC 9470 in a `WWW-Authenticate` header: the scheme `Bearer`
 * with `error="insufficient_user_authentication"`.
 */
public class StepUpChallenge internal constructor(
    /** The requested `acr` values, in the sequence of preference. Empty if the challenge has none. */
    public val acrValues: List<String>,
    /** The maximum age of the authentication in seconds, or null. */
    public val maxAge: Long?,
) {
    /** The exception for this challenge. */
    public fun toException(status: Int? = null): StepUpRequiredException = StepUpRequiredException(acrValues, maxAge, status)

    public companion object {
        /**
         * Parses the values of the `WWW-Authenticate` header lines of one response (RFC 9110,
         * section 11.6.1). Returns the step-up challenge, or null if the response has none.
         */
        @JvmStatic
        public fun parse(headerValues: List<String>): StepUpChallenge? {
            for (challenge in parseChallenges(headerValues)) {
                if (!challenge.scheme.equals("Bearer", ignoreCase = true)) continue
                if (challenge.params["error"] != "insufficient_user_authentication") continue
                val acr = challenge.params["acr_values"]?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
                val maxAge = challenge.params["max_age"]?.takeIf { v -> v.isNotEmpty() && v.all { it in '0'..'9' } }?.toLongOrNull()
                return StepUpChallenge(acr, maxAge)
            }
            return null
        }

        /** Parses one header value. */
        @JvmStatic
        public fun parse(headerValue: String): StepUpChallenge? = parse(listOf(headerValue))
    }
}

/** One challenge: the scheme and its parameters. The parameter names are in lowercase. */
internal class Challenge(val scheme: String, val params: Map<String, String>)

/*
 * A parser of the challenge list of RFC 9110, section 11.6.1:
 *
 *   challenge  = auth-scheme [ 1*SP ( token68 / #auth-param ) ]
 *   auth-param = token BWS "=" BWS ( token / quoted-string )
 *
 * Commas separate the parameters and the challenges. Two or more header lines are one
 * list. The parser ignores the parts that it cannot read.
 */
internal fun parseChallenges(headerValues: List<String>): List<Challenge> {
    val s = headerValues.joinToString(",")
    var i = 0
    val out = mutableListOf<Challenge>()

    fun isTchar(c: Char): Boolean = c.isLetterOrDigit() || c in "!#$%&'*+-.^_`|~"
    fun isToken68(c: Char): Boolean = c.isLetterOrDigit() || c in "-._~+/"
    fun skipSpaces() { while (i < s.length && (s[i] == ' ' || s[i] == '\t')) i++ }
    fun skipSpacesAndCommas() { while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == ',')) i++ }
    fun readToken(): String { val start = i; while (i < s.length && isTchar(s[i])) i++; return s.substring(start, i) }
    /* An unquoted value: the parser also accepts characters that are not tchar, for example ":". */
    fun readBareValue(): String { val start = i; while (i < s.length && s[i] != ',' && s[i] != ' ' && s[i] != '\t') i++; return s.substring(start, i) }
    fun readQuoted(): String {
        val sb = StringBuilder()
        i++ // the opening quote
        while (i < s.length && s[i] != '"') {
            if (s[i] == '\\' && i + 1 < s.length) i++
            sb.append(s[i]); i++
        }
        if (i < s.length) i++ // the closing quote
        return sb.toString()
    }

    /* True if a parameter starts at position i: token BWS "=" and no second "=". */
    fun paramStartsHere(): Boolean {
        var j = i
        while (j < s.length && isTchar(s[j])) j++
        if (j == i) return false
        while (j < s.length && (s[j] == ' ' || s[j] == '\t')) j++
        return j < s.length && s[j] == '=' && (j + 1 >= s.length || s[j + 1] != '=')
    }

    while (true) {
        skipSpacesAndCommas()
        if (i >= s.length) break
        val scheme = readToken()
        if (scheme.isEmpty()) { i++; continue }
        val params = linkedMapOf<String, String>()
        skipSpaces()
        // token68: a run of token68 characters, then "=" characters, then the end of the challenge.
        if (i < s.length && !paramStartsHere() && isToken68(s[i])) {
            while (i < s.length && isToken68(s[i])) i++
            while (i < s.length && s[i] == '=') i++
        } else {
            while (i < s.length) {
                skipSpaces()
                if (!paramStartsHere()) break
                val name = readToken().lowercase()
                skipSpaces()
                i++ // "="
                skipSpaces()
                val value = if (i < s.length && s[i] == '"') readQuoted() else readBareValue()
                if (name !in params) params[name] = value
                skipSpaces()
                if (i < s.length && s[i] == ',') {
                    // A comma ends the parameter. The next item is a parameter or a new challenge.
                    val mark = i
                    skipSpacesAndCommas()
                    if (!paramStartsHere()) { i = mark; break }
                } else {
                    break
                }
            }
        }
        out += Challenge(scheme, params)
        // Go to the next comma: the end of this challenge.
        while (i < s.length && s[i] != ',') {
            if (s[i] == '"') readQuoted() else i++
        }
    }
    return out
}
