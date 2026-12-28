package tr.ibb.phoenix.web;

import java.util.regex.Pattern;

/**
 * Masks secrets in console lines before they reach the browser: the user name and password in a
 * URL, the value of an Authorization header and the value of keys that name a secret
 * (password, passwd, pwd, secret, token, apikey/api-key, credential). It is a safety net:
 * a secret printed under any other name is not recognized.
 */
public final class LogRedactor {
    static final String MASK = "***";

    /** "Authorization: Basic abc", "Authorization=Bearer abc" → the scheme and value are masked. */
    private static final Pattern AUTHORIZATION = Pattern.compile(
            "(?i)(\\bauthorization[ \\t]*[:=][ \\t]*)(?:(?:basic|bearer|digest|negotiate)[ \\t]+)?[^\\s,;]+");

    /** "http://user:password@host" → "http://***@host". */
    private static final Pattern URL_CREDENTIALS = Pattern.compile(
            "(\\b[a-zA-Z][a-zA-Z0-9+.-]*://)[^/\\s:@]+:[^/\\s@]+@");

    /**
     * "key=value" or "key: value" where the key names a secret. A colon needs a space after it so
     * that compiler locations such as "TokenService.java:[12,5]" stay readable.
     */
    private static final Pattern SECRET_VALUE = Pattern.compile(
            "(?i)([\\w.-]*(?:password|passwd|pwd|secret|token|api[-_]?key|credential)[\\w.-]*"
                    + "(?:[ \\t]*=[ \\t]*|:[ \\t]+))(\"[^\"\\r\\n]*\"|'[^'\\r\\n]*'|[^\\s,;&\"']+)");

    private LogRedactor() {
    }

    /** Returns the text with secrets replaced by "***"; null stays null. */
    public static String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = AUTHORIZATION.matcher(text).replaceAll("$1" + MASK);
        result = URL_CREDENTIALS.matcher(result).replaceAll("$1" + MASK + "@");
        return SECRET_VALUE.matcher(result).replaceAll("$1" + MASK);
    }
}
