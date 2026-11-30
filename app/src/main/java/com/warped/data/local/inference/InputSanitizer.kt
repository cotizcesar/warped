package com.warped.data.local.inference

import timber.log.Timber
import java.text.Normalizer
import javax.inject.Inject

class InputSanitizer @Inject constructor() {

    fun sanitize(input: String): String {
        var result = Normalizer.normalize(input, Normalizer.Form.NFC)
        result = CONTROL_CHARS.replace(result, "")
        result = ZERO_WIDTH_CHARS.replace(result, "")
        result = stripLoneSurrogates(result)

        if (result != input) {
            Timber.d("InputSanitizer: sanitized input (${input.length} -> ${result.length} chars)")
        }
        return result
    }

    /** Removes only unpaired UTF-16 surrogates, preserving valid surrogate pairs (emojis). */
    private fun stripLoneSurrogates(s: String): String {
        var needsStrip = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (Character.isHighSurrogate(c)) {
                if (i + 1 < s.length && Character.isLowSurrogate(s[i + 1])) {
                    i += 2
                    continue
                }
                needsStrip = true
                break
            } else if (Character.isLowSurrogate(c)) {
                needsStrip = true
                break
            }
            i++
        }
        if (!needsStrip) return s
        val sb = StringBuilder(s.length)
        var j = 0
        while (j < s.length) {
            val c = s[j]
            if (Character.isHighSurrogate(c)) {
                if (j + 1 < s.length && Character.isLowSurrogate(s[j + 1])) {
                    sb.append(c).append(s[j + 1])
                    j += 2
                } else {
                    j++
                }
            } else if (Character.isLowSurrogate(c)) {
                j++
            } else {
                sb.append(c)
                j++
            }
        }
        return sb.toString()
    }

    private companion object {
        val CONTROL_CHARS = Regex("""[\u0000-\u0008\u000B\u000C\u000E-\u001F]""")
        val ZERO_WIDTH_CHARS = Regex("""[\u200B\u200C\u200D\uFEFF]""")
    }
}
